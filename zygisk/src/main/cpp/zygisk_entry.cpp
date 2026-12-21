#include <android/log.h>
#include <dobby.h>
#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

#include <atomic>
#include <cstdint>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <string_view>
#include <thread>
#include <unordered_map>
#include <vector>

#include "xdl.h"
#include "zygisk.hpp"

import lsplant;

// Reuse our verified SensorService native hook compiled directly into this library.
extern "C" {
JNIEXPORT jint JNICALL Java_com_envspoofer_app_xposed_NativeSensorHook_nativeInstall(
    JNIEnv* env, jclass clazz);
JNIEXPORT jint JNICALL Java_com_envspoofer_app_xposed_NativeSensorHook_nativeUninstall(
    JNIEnv* env, jclass clazz);
JNIEXPORT void JNICALL Java_com_envspoofer_app_xposed_NativeSensorHook_nativeSetStepHandles(
    JNIEnv* env, jclass clazz, jintArray counterHandles, jintArray detectorHandles);
JNIEXPORT void JNICALL Java_com_envspoofer_app_xposed_NativeSensorHook_nativeUpdateState(
    JNIEnv* env,
    jclass clazz,
    jboolean active,
    jboolean applyToAll,
    jint defaultProfileIndex,
    jint profileCount,
    jfloatArray packedProfiles,
    jlongArray profileStepCounts,
    jbooleanArray profileStepActive,
    jobjectArray allowPackages,
    jintArray allowProfileIndices,
    jobjectArray denyPackages,
    jboolean strictIsolation,
    jboolean strictAll,
    jobjectArray strictAllowPackages);
}

namespace {

constexpr const char* kTag = "EnvSpooferZygisk";
constexpr const char* kModuleDexPath = "/data/adb/modules/envspoofer_zygisk/classes.dex";
constexpr const char* kHotReloadDexPath = "/data/misc/envspoofer/classes.dex";
constexpr const char* kHotReloadTokenPath = "/data/misc/envspoofer/dex_reload_token";
constexpr const char* kDisableMarkerPath = "/data/misc/envspoofer/disable_zygisk";
constexpr uint8_t kCmdGetDex = 1;
constexpr uint8_t kCmdCheckEnabled = 2;
constexpr uint32_t kMaxDexBytes = 16U * 1024U * 1024U;

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, kTag, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, kTag, __VA_ARGS__)

std::atomic<bool> g_lsplant_ready{false};
// Backing DEX buffers kept pinned so ART InMemoryDexClassLoader never sees a dangling pointer.
std::mutex g_dex_mutex;
std::vector<std::unique_ptr<std::vector<uint8_t>>> g_pinned_dex_buffers;
jobject g_active_dex_loader = nullptr;

// Persistent flat delegation registry across DEX hot-reloads (never calls lsplant::UnHook).
struct RootHookSlot {
    jobject root_hooker;      // GlobalRef to the original LsplantHooker bound in LSPlant
    jmethodID set_delegate;   // setDelegate(Ljava/lang/Object;Ljava/lang/reflect/Method;)V
    jmethodID clear_reload;   // clearForHotReload()V
    jobject backup_method;    // GlobalRef to LSPlant's backup Method
};

std::mutex g_root_hooks_mutex;
std::unordered_map<jmethodID, RootHookSlot> g_root_hooks;

struct ChainedSlotRecord {
    void* target;
    void** slot;
    void* previous;
    bool restore_rx;
};

std::mutex g_chain_mutex;
std::vector<ChainedSlotRecord> g_chained_slots;

inline void SetPageProt(void* addr, size_t len, int prot) {
    const uintptr_t page_size = static_cast<uintptr_t>(sysconf(_SC_PAGESIZE));
    const uintptr_t start = reinterpret_cast<uintptr_t>(addr) & ~(page_size - 1U);
    const uintptr_t end = (reinterpret_cast<uintptr_t>(addr) + len + page_size - 1U) & ~(page_size - 1U);
    ::mprotect(reinterpret_cast<void*>(start), end - start, prot);
}

inline void MakeRangeRwx(void* target) {
    SetPageProt(target, 32U, PROT_READ | PROT_WRITE | PROT_EXEC);
}

#if defined(__aarch64__)
inline bool IsIgnorablePrologueInsn(uint32_t insn) {
    return insn == 0xD503201Fu ||  // nop
           insn == 0xD503245Fu ||  // bti c
           insn == 0xD50324DFu ||  // bti jc
           insn == 0xD503233Fu;    // paciasp
}

inline bool TryPatchLiteralSlot(void* original_target, void** slot, void* hooker, bool restore_rx, void** out_prev) {
    if (slot == nullptr) return false;
    void* prev = nullptr;
    std::memcpy(&prev, slot, sizeof(prev));
    if (prev == nullptr || prev == hooker) return false;

    SetPageProt(slot, sizeof(void*), restore_rx ? (PROT_READ | PROT_WRITE | PROT_EXEC) : (PROT_READ | PROT_WRITE));
    std::memcpy(slot, &hooker, sizeof(hooker));
    __sync_synchronize();
    __builtin___clear_cache(reinterpret_cast<char*>(slot), reinterpret_cast<char*>(slot) + sizeof(void*));
    if (restore_rx) {
        SetPageProt(slot, sizeof(void*), PROT_READ | PROT_EXEC);
    }

    {
        std::lock_guard<std::mutex> lock(g_chain_mutex);
        g_chained_slots.push_back(ChainedSlotRecord{original_target, slot, prev, restore_rx});
    }
    *out_prev = prev;
    return true;
}

// Safely chain into an already-installed ARM64 trampoline (e.g. from LSPosed's LSPlant/Dobby/ShadowHook)
// instead of letting Dobby 1.2 mis-relocate an existing LDR X17, #imm; BR X17 stub.
bool TryChainExistingArm64Stub(void* original_target, void* cur, void* hooker, int depth, void** out_prev) {
    if (cur == nullptr || depth > 4) return false;
    const auto* insns = reinterpret_cast<const uint32_t*>(cur);
    const uint32_t i0 = insns[0];
    const uint32_t i1 = insns[1];
    const uint32_t i2 = insns[2];

    // Case 1: Optional BTI/NOP/PACIASP prefix followed by LDR X16/X17, #imm19; BR X16/X17
    for (int base = 0; base <= 1; ++base) {
        if (base == 1 && !IsIgnorablePrologueInsn(i0)) continue;
        const uint32_t ldr = insns[base];
        const uint32_t br = insns[base + 1];
        if ((ldr & 0xFF000000u) == 0x58000000u) {
            const uint32_t rt = ldr & 0x1Fu;
            if ((rt == 16u || rt == 17u) && br == (0xD61F0000u | (rt << 5))) {
                int32_t imm19 = static_cast<int32_t>((ldr >> 5) & 0x7FFFFu);
                if (imm19 & 0x40000) imm19 |= ~0x7FFFF;
                const uintptr_t ldr_pc = reinterpret_cast<uintptr_t>(&insns[base]);
                auto** slot = reinterpret_cast<void**>(ldr_pc + static_cast<intptr_t>(imm19) * 4);
                if (TryPatchLiteralSlot(original_target, slot, hooker, /*restore_rx=*/true, out_prev)) {
                    LOGI("InlineHooker chained LDR+BR stub at %p (slot=%p prev=%p)", cur, slot, *out_prev);
                    return true;
                }
            }
        }
    }

    // Case 2: Unconditional near branch B <imm26> (e.g. Dobby NearBranch / ShadowHook island)
    if ((i0 & 0xFC000000u) == 0x14000000u) {
        int32_t imm26 = static_cast<int32_t>(i0 & 0x03FFFFFFu);
        if (imm26 & 0x02000000) imm26 |= ~0x03FFFFFF;
        void* next = reinterpret_cast<void*>(reinterpret_cast<uintptr_t>(cur) + static_cast<intptr_t>(imm26) * 4);
        if (next != cur && TryChainExistingArm64Stub(original_target, next, hooker, depth + 1, out_prev)) {
            return true;
        }
    }

    // Case 3: ADRP X16/X17, page; LDR X16/X17, [X16/X17, #imm12*8]; BR X16/X17
    if ((i0 & 0x9F00001Eu) == 0x90000010u) {
        const uint32_t rt = i0 & 0x1Fu;
        if ((rt == 16u || rt == 17u) &&
            (i1 & 0xFFC003FFu) == (0xF9400000u | (rt << 5) | rt) &&
            i2 == (0xD61F0000u | (rt << 5))) {
            const uint32_t immlo = (i0 >> 29) & 0x3u;
            const uint32_t immhi = (i0 >> 5) & 0x7FFFFu;
            int64_t imm21 = static_cast<int64_t>((immhi << 2) | immlo);
            if (imm21 & 0x100000LL) imm21 |= ~0x1FFFFFLL;
            const uintptr_t page = (reinterpret_cast<uintptr_t>(cur) & ~0xFFFULL) + static_cast<uintptr_t>(imm21 << 12);
            const uintptr_t off = static_cast<uintptr_t>((i1 >> 10) & 0xFFFu) * 8U;
            auto** slot = reinterpret_cast<void**>(page + off);
            if (TryPatchLiteralSlot(original_target, slot, hooker, /*restore_rx=*/false, out_prev)) {
                LOGI("InlineHooker chained ADRP+LDR+BR stub at %p (slot=%p prev=%p)", cur, slot, *out_prev);
                return true;
            }
        }
    }

    return false;
}
// Replace Dobby 1.2's 16-byte PC-relative `LDR X17, #8; BR X17; .quad dest` stub with a
// 16-byte pure-instruction, 100% position-independent `MOVZ/MOVK/MOVK + BR X17` sequence.
// This ensures any downstream module using Dobby 1.2 (e.g. libmitsuha_hooks.so / LSPosed)
// that hooks the same ART function AFTER us can relocate all 4 instructions verbatim without
// tripping Dobby 1.2's ARM64 `LDR (literal)` relocation bug.
inline void RewriteDobbyStubToPicMovBr(void* target) {
    auto* insns = reinterpret_cast<uint32_t*>(target);
    if (insns[0] != 0x58000051u || insns[1] != 0xD61F0220u) {
        return;
    }
    uintptr_t dest = 0;
    std::memcpy(&dest, reinterpret_cast<const uint8_t*>(target) + 8, sizeof(dest));
    if (dest == 0 || (dest >> 48) != 0) {
        return;
    }
    const uint32_t pic_stub[4] = {
        0xD2800011u | (static_cast<uint32_t>((dest >> 0) & 0xFFFFu) << 5),   // movz x17, #imm16
        0xF2A00011u | (static_cast<uint32_t>((dest >> 16) & 0xFFFFu) << 5),  // movk x17, #imm16, lsl #16
        0xF2C00011u | (static_cast<uint32_t>((dest >> 32) & 0xFFFFu) << 5),  // movk x17, #imm16, lsl #32
        0xD61F0220u,                                                         // br x17
    };
    SetPageProt(target, sizeof(pic_stub), PROT_READ | PROT_WRITE | PROT_EXEC);
    std::memcpy(target, pic_stub, sizeof(pic_stub));
    __sync_synchronize();
    __builtin___clear_cache(reinterpret_cast<char*>(target),
                            reinterpret_cast<char*>(target) + sizeof(pic_stub));
    SetPageProt(target, sizeof(pic_stub), PROT_READ | PROT_EXEC);
    LOGI("InlineHooker rewrote Dobby stub at %p -> PIC MOVZ/MOVK/BR (dest=0x%lx)",
         target, static_cast<unsigned long>(dest));
}
#endif

void* InlineHooker(void* target, void* hooker) {
    if (target == nullptr || hooker == nullptr) return nullptr;
#if defined(__aarch64__)
    const auto* w = reinterpret_cast<const uint32_t*>(target);
    void* chained_prev = nullptr;
    if (TryChainExistingArm64Stub(target, target, hooker, 0, &chained_prev)) {
        return chained_prev;
    }
    LOGI("InlineHooker DobbyHook target=%p insns=[%08x %08x %08x %08x]",
         target, w[0], w[1], w[2], w[3]);
#endif
    MakeRangeRwx(target);
    void* origin = nullptr;
    if (DobbyHook(target, hooker, &origin) == RS_SUCCESS) {
#if defined(__aarch64__)
        RewriteDobbyStubToPicMovBr(target);
#endif
        return origin;
    }
    return nullptr;
}

bool InlineUnhooker(void* func) {
    if (func == nullptr) return false;
    {
        std::lock_guard<std::mutex> lock(g_chain_mutex);
        for (auto it = g_chained_slots.begin(); it != g_chained_slots.end(); ++it) {
            if (it->target == func) {
                SetPageProt(it->slot, sizeof(void*),
                            it->restore_rx ? (PROT_READ | PROT_WRITE | PROT_EXEC) : (PROT_READ | PROT_WRITE));
                std::memcpy(it->slot, &it->previous, sizeof(void*));
                __sync_synchronize();
                __builtin___clear_cache(reinterpret_cast<char*>(it->slot),
                                        reinterpret_cast<char*>(it->slot) + sizeof(void*));
                if (it->restore_rx) {
                    SetPageProt(it->slot, sizeof(void*), PROT_READ | PROT_EXEC);
                }
                g_chained_slots.erase(it);
                return true;
            }
        }
    }
    return DobbyDestroy(func) == RT_SUCCESS;
}

bool ReadExact(int fd, void* buf, size_t len) {
    auto* p = static_cast<uint8_t*>(buf);
    size_t done = 0;
    while (done < len) {
        ssize_t n = ::read(fd, p + done, len - done);
        if (n < 0) {
            if (errno == EINTR) continue;
            return false;
        }
        if (n == 0) return false;
        done += static_cast<size_t>(n);
    }
    return true;
}

bool WriteExact(int fd, const void* buf, size_t len) {
    const auto* p = static_cast<const uint8_t*>(buf);
    size_t done = 0;
    while (done < len) {
        ssize_t n = ::write(fd, p + done, len - done);
        if (n < 0) {
            if (errno == EINTR) continue;
            return false;
        }
        if (n == 0) return false;
        done += static_cast<size_t>(n);
    }
    return true;
}

bool ClearException(JNIEnv* env, const char* where) {
    if (!env->ExceptionCheck()) return false;
    env->ExceptionDescribe();
    env->ExceptionClear();
    LOGE("JNI exception in %s", where);
    return true;
}

jobject JNICALL NativeHookMethod(JNIEnv* env, jclass, jobject target, jobject hooker, jobject callback) {
    if (!g_lsplant_ready.load(std::memory_order_acquire) ||
        target == nullptr || hooker == nullptr || callback == nullptr) {
        return nullptr;
    }

    jmethodID key = env->FromReflectedMethod(target);
    if (ClearException(env, "NativeHookMethod:FromReflectedMethod")) {
        key = nullptr;
    }

    if (key != nullptr) {
        RootHookSlot existing{};
        bool found = false;
        {
            std::lock_guard<std::mutex> lock(g_root_hooks_mutex);
            auto it = g_root_hooks.find(key);
            if (it != g_root_hooks.end()) {
                existing = it->second;
                found = true;
            }
        }
        if (found) {
            // Set backup on the new hooker BEFORE switching the root delegate so concurrent callers
            // never observe a null backup.
            jclass new_hooker_cls = env->GetObjectClass(hooker);
            if (new_hooker_cls != nullptr) {
                jmethodID set_backup_mid = env->GetMethodID(
                    new_hooker_cls, "setBackup", "(Ljava/lang/reflect/Method;)V");
                if (!ClearException(env, "NativeHookMethod:getSetBackup") && set_backup_mid != nullptr) {
                    env->CallVoidMethod(hooker, set_backup_mid, existing.backup_method);
                    ClearException(env, "NativeHookMethod:callSetBackup");
                }
                env->DeleteLocalRef(new_hooker_cls);
            }
            if (existing.set_delegate != nullptr) {
                env->CallVoidMethod(existing.root_hooker, existing.set_delegate, hooker, callback);
                ClearException(env, "NativeHookMethod:setDelegate");
            }
            return env->NewLocalRef(existing.backup_method);
        }
    }

    jobject backup = lsplant::Hook(env, target, hooker, callback);
    if (backup != nullptr && key != nullptr) {
        jclass hooker_cls = env->GetObjectClass(hooker);
        jmethodID set_delegate_mid = nullptr;
        jmethodID clear_reload_mid = nullptr;
        if (hooker_cls != nullptr) {
            set_delegate_mid = env->GetMethodID(
                hooker_cls, "setDelegate", "(Ljava/lang/Object;Ljava/lang/reflect/Method;)V");
            ClearException(env, "NativeHookMethod:getSetDelegate");
            clear_reload_mid = env->GetMethodID(hooker_cls, "clearForHotReload", "()V");
            ClearException(env, "NativeHookMethod:getClearForHotReload");
            env->DeleteLocalRef(hooker_cls);
        }
        jclass accessible_cls = env->FindClass("java/lang/reflect/AccessibleObject");
        if (!ClearException(env, "NativeHookMethod:AccessibleObject") && accessible_cls != nullptr) {
            jmethodID set_acc = env->GetMethodID(accessible_cls, "setAccessible", "(Z)V");
            if (!ClearException(env, "NativeHookMethod:setAccessible") && set_acc != nullptr) {
                env->CallVoidMethod(backup, set_acc, JNI_TRUE);
                ClearException(env, "NativeHookMethod:callSetAccessible");
            }
            env->DeleteLocalRef(accessible_cls);
        }
        std::lock_guard<std::mutex> lock(g_root_hooks_mutex);
        g_root_hooks.emplace(
            key,
            RootHookSlot{
                .root_hooker = env->NewGlobalRef(hooker),
                .set_delegate = set_delegate_mid,
                .clear_reload = clear_reload_mid,
                .backup_method = env->NewGlobalRef(backup),
            });
    }
    return backup;
}

size_t ClearAllRootHooks(JNIEnv* env) {
    std::vector<RootHookSlot> snapshot;
    {
        std::lock_guard<std::mutex> lock(g_root_hooks_mutex);
        snapshot.reserve(g_root_hooks.size());
        for (const auto& kv : g_root_hooks) {
            snapshot.push_back(kv.second);
        }
    }
    for (const auto& slot : snapshot) {
        if (slot.root_hooker != nullptr && slot.clear_reload != nullptr) {
            env->CallVoidMethod(slot.root_hooker, slot.clear_reload);
            ClearException(env, "ClearAllRootHooks");
        }
    }
    return snapshot.size();
}

jboolean JNICALL NativeDeoptimize(JNIEnv* env, jclass, jobject target) {
    if (!g_lsplant_ready.load(std::memory_order_acquire) || target == nullptr) {
        return JNI_FALSE;
    }
    return lsplant::Deoptimize(env, target) ? JNI_TRUE : JNI_FALSE;
}

jboolean JNICALL NativeIsLsplantReady(JNIEnv*, jclass) {
    return g_lsplant_ready.load(std::memory_order_acquire) ? JNI_TRUE : JNI_FALSE;
}

bool InitLsplant(JNIEnv* env) {
    if (g_lsplant_ready.load(std::memory_order_acquire)) return true;

    auto art = std::unique_ptr<void, decltype(&xdl_close)>{
        xdl_open("libart.so", XDL_DEFAULT), xdl_close};
    if (!art) {
        LOGE("xdl_open(libart.so) failed");
        return false;
    }

    lsplant::InitInfo init_info{
        .inline_hooker = InlineHooker,
        .inline_unhooker = InlineUnhooker,
        .art_symbol_resolver =
            [&](std::string_view symbol) -> void* {
                std::string sym(symbol);
                void* p = xdl_sym(art.get(), sym.c_str(), nullptr);
                if (p == nullptr) {
                    p = xdl_dsym(art.get(), sym.c_str(), nullptr);
                }
                return p;
            },
        .art_symbol_prefix_resolver =
            [&](std::string_view symbol) -> void* {
                std::string sym(symbol);
                void* p = xdl_sym(art.get(), sym.c_str(), nullptr);
                if (p == nullptr) {
                    p = xdl_dsym_prefix(art.get(), sym.c_str(), nullptr);
                }
                return p;
            },
        .generated_class_name = "EnvSpooferHooker_",
        .generated_source_name = "EnvSpoofer",
        .generated_field_name = "hooker",
        .generated_method_name = "{target}",
    };

    const bool ok = lsplant::Init(env, init_info);
    if (ClearException(env, "lsplant::Init") || !ok) {
        LOGE("lsplant::Init failed");
        return false;
    }
    g_lsplant_ready.store(true, std::memory_order_release);
    LOGI("lsplant::Init succeeded");
    return true;
}

void TrustInMemoryDexClassLoader(JNIEnv* env, jobject loader) {
    jclass base_cl = env->FindClass("dalvik/system/BaseDexClassLoader");
    if (ClearException(env, "FindClass(BaseDexClassLoader)") || base_cl == nullptr) return;
    jfieldID path_list_fid = env->GetFieldID(base_cl, "pathList", "Ldalvik/system/DexPathList;");
    if (ClearException(env, "GetFieldID(pathList)") || path_list_fid == nullptr) return;
    jobject path_list = env->GetObjectField(loader, path_list_fid);
    if (ClearException(env, "GetObjectField(pathList)") || path_list == nullptr) return;

    jclass path_list_cls = env->GetObjectClass(path_list);
    jfieldID elements_fid = env->GetFieldID(path_list_cls, "dexElements", "[Ldalvik/system/DexPathList$Element;");
    if (ClearException(env, "GetFieldID(dexElements)") || elements_fid == nullptr) return;
    auto elements = static_cast<jobjectArray>(env->GetObjectField(path_list, elements_fid));
    if (ClearException(env, "GetObjectField(dexElements)") || elements == nullptr) return;

    jclass elem_cls = env->FindClass("dalvik/system/DexPathList$Element");
    if (ClearException(env, "FindClass(Element)") || elem_cls == nullptr) return;
    jfieldID dex_file_fid = env->GetFieldID(elem_cls, "dexFile", "Ldalvik/system/DexFile;");
    if (ClearException(env, "GetFieldID(dexFile)") || dex_file_fid == nullptr) return;

    jclass dex_file_cls = env->FindClass("dalvik/system/DexFile");
    if (ClearException(env, "FindClass(DexFile)") || dex_file_cls == nullptr) return;
    jfieldID cookie_fid = env->GetFieldID(dex_file_cls, "mCookie", "Ljava/lang/Object;");
    if (ClearException(env, "GetFieldID(mCookie)") || cookie_fid == nullptr) return;

    const jsize count = env->GetArrayLength(elements);
    int trusted = 0;
    for (jsize i = 0; i < count; ++i) {
        jobject elem = env->GetObjectArrayElement(elements, i);
        if (elem == nullptr) continue;
        jobject dex_file = env->GetObjectField(elem, dex_file_fid);
        if (dex_file != nullptr) {
            jobject cookie = env->GetObjectField(dex_file, cookie_fid);
            if (cookie != nullptr && lsplant::MakeDexFileTrusted(env, cookie)) {
                trusted++;
            }
            ClearException(env, "MakeDexFileTrusted");
            env->DeleteLocalRef(cookie);
            env->DeleteLocalRef(dex_file);
        }
        env->DeleteLocalRef(elem);
    }
    LOGI("Trusted %d/%d in-memory DexFile cookie(s)", trusted, static_cast<int>(count));
}

jclass LoadClassFromLoader(JNIEnv* env, jobject loader, const char* className) {
    jclass cl_cls = env->FindClass("java/lang/ClassLoader");
    if (ClearException(env, "FindClass(ClassLoader)") || cl_cls == nullptr) return nullptr;
    jmethodID load_mid = env->GetMethodID(cl_cls, "loadClass", "(Ljava/lang/String;)Ljava/lang/Class;");
    if (ClearException(env, "GetMethodID(loadClass)") || load_mid == nullptr) return nullptr;
    jstring name_str = env->NewStringUTF(className);
    auto result = static_cast<jclass>(env->CallObjectMethod(loader, load_mid, name_str));
    env->DeleteLocalRef(name_str);
    if (ClearException(env, className)) return nullptr;
    return result;
}

bool RegisterBridgeNatives(JNIEnv* env, jobject loader) {
    jclass bridge_cls = LoadClassFromLoader(env, loader, "com.envspoofer.app.xposed.ZygiskHookBridge");
    if (bridge_cls == nullptr) {
        LOGE("Failed to load ZygiskHookBridge");
        return false;
    }
    static const JNINativeMethod kBridgeMethods[] = {
        {
            "nativeHookMethod",
            "(Ljava/lang/reflect/Method;Ljava/lang/Object;Ljava/lang/reflect/Method;)Ljava/lang/reflect/Method;",
            reinterpret_cast<void*>(NativeHookMethod),
        },
        {
            "nativeDeoptimize",
            "(Ljava/lang/reflect/Method;)Z",
            reinterpret_cast<void*>(NativeDeoptimize),
        },
        {
            "nativeIsLsplantReady",
            "()Z",
            reinterpret_cast<void*>(NativeIsLsplantReady),
        },
    };
    if (env->RegisterNatives(bridge_cls, kBridgeMethods, 3) != JNI_OK ||
        ClearException(env, "RegisterNatives(ZygiskHookBridge)")) {
        LOGE("RegisterNatives(ZygiskHookBridge) failed");
        return false;
    }
    return true;
}

void RegisterSensorNatives(JNIEnv* env, jobject loader) {
    jclass sensor_cls = LoadClassFromLoader(env, loader, "com.envspoofer.app.xposed.NativeSensorHook");
    if (sensor_cls == nullptr) {
        LOGE("Failed to load NativeSensorHook");
        return;
    }
    static const JNINativeMethod kSensorMethods[] = {
        {
            "nativeInstall",
            "()I",
            reinterpret_cast<void*>(Java_com_envspoofer_app_xposed_NativeSensorHook_nativeInstall),
        },
        {
            "nativeUninstall",
            "()I",
            reinterpret_cast<void*>(Java_com_envspoofer_app_xposed_NativeSensorHook_nativeUninstall),
        },
        {
            "nativeSetStepHandles",
            "([I[I)V",
            reinterpret_cast<void*>(Java_com_envspoofer_app_xposed_NativeSensorHook_nativeSetStepHandles),
        },
        {
            "nativeUpdateState",
            "(ZZII[F[J[Z[Ljava/lang/String;[I[Ljava/lang/String;ZZ[Ljava/lang/String;)V",
            reinterpret_cast<void*>(Java_com_envspoofer_app_xposed_NativeSensorHook_nativeUpdateState),
        },
    };
    if (env->RegisterNatives(sensor_cls, kSensorMethods, 4) != JNI_OK ||
        ClearException(env, "RegisterNatives(NativeSensorHook)")) {
        LOGE("RegisterNatives(NativeSensorHook) failed");
        return;
    }
    jmethodID mark_mid = env->GetStaticMethodID(sensor_cls, "markNativePreRegistered", "()V");
    if (!ClearException(env, "GetStaticMethodID(markNativePreRegistered)") && mark_mid != nullptr) {
        env->CallStaticVoidMethod(sensor_cls, mark_mid);
        ClearException(env, "CallStaticVoidMethod(markNativePreRegistered)");
    }
    LOGI("Registered embedded NativeSensorHook JNI methods");
}

bool CanLoadClass(JNIEnv* env, jobject loader, const char* className) {
    if (loader == nullptr) return false;
    jclass cl_cls = env->FindClass("java/lang/ClassLoader");
    if (ClearException(env, "CanLoadClass:ClassLoader") || cl_cls == nullptr) return false;
    jmethodID load_mid = env->GetMethodID(cl_cls, "loadClass", "(Ljava/lang/String;)Ljava/lang/Class;");
    if (ClearException(env, "CanLoadClass:loadClass") || load_mid == nullptr) return false;
    jstring name_str = env->NewStringUTF(className);
    jobject cls = env->CallObjectMethod(loader, load_mid, name_str);
    env->DeleteLocalRef(name_str);
    env->DeleteLocalRef(cl_cls);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return false;
    }
    if (cls != nullptr) {
        env->DeleteLocalRef(cls);
        return true;
    }
    return false;
}

jobject FindSystemServerClassLoader(JNIEnv* env) {
    // 1. Check system ClassLoader first.
    jclass cl_cls = env->FindClass("java/lang/ClassLoader");
    if (!ClearException(env, "FindSS:ClassLoader") && cl_cls != nullptr) {
        jmethodID get_sys = env->GetStaticMethodID(cl_cls, "getSystemClassLoader", "()Ljava/lang/ClassLoader;");
        if (!ClearException(env, "FindSS:getSystemClassLoader") && get_sys != nullptr) {
            jobject sys_cl = env->CallStaticObjectMethod(cl_cls, get_sys);
            if (!ClearException(env, "FindSS:callGetSystemCL") && sys_cl != nullptr) {
                if (CanLoadClass(env, sys_cl, "com.android.server.SystemServer")) {
                    env->DeleteLocalRef(cl_cls);
                    return sys_cl;
                }
                env->DeleteLocalRef(sys_cl);
            }
        }
        env->DeleteLocalRef(cl_cls);
    }

    // 2. Inspect live threads' contextClassLoader (ZygoteInit sets SYSTEMSERVERCLASSPATH on the main thread
    //    right AFTER forkSystemServer + zygisk_lsposed + libmitsuha_hooks.so have completed).
    jclass thread_cls = env->FindClass("java/lang/Thread");
    if (ClearException(env, "FindSS:Thread") || thread_cls == nullptr) return nullptr;
    jmethodID get_all = env->GetStaticMethodID(thread_cls, "getAllStackTraces", "()Ljava/util/Map;");
    jmethodID get_ccl = env->GetMethodID(thread_cls, "getContextClassLoader", "()Ljava/lang/ClassLoader;");
    if (ClearException(env, "FindSS:ThreadMids") || get_all == nullptr || get_ccl == nullptr) {
        env->DeleteLocalRef(thread_cls);
        return nullptr;
    }
    jobject map = env->CallStaticObjectMethod(thread_cls, get_all);
    if (ClearException(env, "FindSS:getAllStackTraces") || map == nullptr) {
        env->DeleteLocalRef(thread_cls);
        return nullptr;
    }

    jclass map_cls = env->FindClass("java/util/Map");
    jmethodID key_set_mid = env->GetMethodID(map_cls, "keySet", "()Ljava/util/Set;");
    jobject keys = env->CallObjectMethod(map, key_set_mid);
    jclass set_cls = env->FindClass("java/util/Set");
    jmethodID to_array_mid = env->GetMethodID(set_cls, "toArray", "()[Ljava/lang/Object;");
    auto arr = static_cast<jobjectArray>(env->CallObjectMethod(keys, to_array_mid));

    jobject found = nullptr;
    if (!ClearException(env, "FindSS:keySet") && arr != nullptr) {
        const jsize n = env->GetArrayLength(arr);
        for (jsize i = 0; i < n; ++i) {
            jobject th = env->GetObjectArrayElement(arr, i);
            if (th == nullptr) continue;
            jobject ccl = env->CallObjectMethod(th, get_ccl);
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
            } else if (ccl != nullptr) {
                if (CanLoadClass(env, ccl, "com.android.server.SystemServer")) {
                    found = ccl;
                    env->DeleteLocalRef(th);
                    break;
                }
                env->DeleteLocalRef(ccl);
            }
            env->DeleteLocalRef(th);
        }
        env->DeleteLocalRef(arr);
    }
    if (keys) env->DeleteLocalRef(keys);
    if (set_cls) env->DeleteLocalRef(set_cls);
    if (map_cls) env->DeleteLocalRef(map_cls);
    if (map) env->DeleteLocalRef(map);
    env->DeleteLocalRef(thread_cls);
    return found;
}

jobject FindCurrentAppClassLoader(JNIEnv* env) {
    jclass at_cls = env->FindClass("android/app/ActivityThread");
    if (ClearException(env, "FindAppCL:ActivityThread") || at_cls == nullptr) return nullptr;
    jmethodID cur_app_mid = env->GetStaticMethodID(at_cls, "currentApplication", "()Landroid/app/Application;");
    if (ClearException(env, "FindAppCL:currentApplicationMid") || cur_app_mid == nullptr) {
        env->DeleteLocalRef(at_cls);
        return nullptr;
    }
    jobject app = env->CallStaticObjectMethod(at_cls, cur_app_mid);
    env->DeleteLocalRef(at_cls);
    if (ClearException(env, "FindAppCL:currentApplication") || app == nullptr) {
        return nullptr;
    }
    jclass ctx_cls = env->FindClass("android/content/Context");
    jmethodID get_cl_mid = env->GetMethodID(ctx_cls, "getClassLoader", "()Ljava/lang/ClassLoader;");
    jobject cl = env->CallObjectMethod(app, get_cl_mid);
    env->DeleteLocalRef(ctx_cls);
    env->DeleteLocalRef(app);
    if (ClearException(env, "FindAppCL:getClassLoader")) return nullptr;
    return cl;
}

bool ReadFileBytes(const char* path, std::vector<uint8_t>& out, uint32_t max_bytes) {
    int fd = ::open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return false;
    struct stat st{};
    if (::fstat(fd, &st) != 0 || st.st_size <= 0 ||
        static_cast<uint64_t>(st.st_size) > max_bytes) {
        ::close(fd);
        return false;
    }
    out.resize(static_cast<size_t>(st.st_size));
    const bool ok = ReadExact(fd, out.data(), out.size());
    ::close(fd);
    if (!ok) out.clear();
    return ok;
}

std::string ReadSmallTextFile(const char* path) {
    std::vector<uint8_t> bytes;
    if (!ReadFileBytes(path, bytes, 256U)) return {};
    std::string s(reinterpret_cast<const char*>(bytes.data()), bytes.size());
    while (!s.empty() && (s.back() == '\n' || s.back() == '\r' || s.back() == ' ')) {
        s.pop_back();
    }
    return s;
}

bool IsDisableMarkerPresent() {
    struct stat st{};
    return ::stat(kDisableMarkerPath, &st) == 0;
}

void ShutdownActiveDexLoader(JNIEnv* env) {
    jobject old_loader = nullptr;
    {
        std::lock_guard<std::mutex> lock(g_dex_mutex);
        old_loader = g_active_dex_loader;
        g_active_dex_loader = nullptr;
    }
    if (old_loader != nullptr) {
        jclass entry_cls = LoadClassFromLoader(env, old_loader, "com.envspoofer.app.xposed.ZygiskEntry");
        if (entry_cls != nullptr) {
            jmethodID mid = env->GetStaticMethodID(entry_cls, "shutdownForHotReload", "()V");
            if (!ClearException(env, "ShutdownActiveDexLoader:getMid") && mid != nullptr) {
                env->CallStaticVoidMethod(entry_cls, mid);
                ClearException(env, "ShutdownActiveDexLoader:call");
            }
            env->DeleteLocalRef(entry_cls);
        }
        env->DeleteGlobalRef(old_loader);
    }
    ClearAllRootHooks(env);
}

bool BootstrapManagedHooks(
    JNIEnv* env,
    std::vector<uint8_t>&& dex_bytes,
    bool is_system_server,
    const std::string& process_name,
    jobject target_class_loader) {
    if (dex_bytes.size() < 112 || std::memcmp(dex_bytes.data(), "dex\n", 4) != 0) {
        LOGE("Invalid DEX payload (size=%zu), skipping bootstrap", dex_bytes.size());
        return false;
    }

    if (!InitLsplant(env)) {
        return false;
    }

    // Keep DEX memory alive permanently because ART's InMemoryDexClassLoader references the backing pointer.
    auto pinned = std::make_unique<std::vector<uint8_t>>(std::move(dex_bytes));
    uint8_t* dex_data = pinned->data();
    const jlong dex_size = static_cast<jlong>(pinned->size());
    {
        std::lock_guard<std::mutex> lock(g_dex_mutex);
        g_pinned_dex_buffers.push_back(std::move(pinned));
    }

    jobject byte_buf = env->NewDirectByteBuffer(dex_data, dex_size);
    if (ClearException(env, "NewDirectByteBuffer") || byte_buf == nullptr) {
        LOGE("Failed to allocate DirectByteBuffer");
        return false;
    }

    jclass cl_cls = env->FindClass("java/lang/ClassLoader");
    jmethodID get_sys_cl = env->GetStaticMethodID(cl_cls, "getSystemClassLoader", "()Ljava/lang/ClassLoader;");
    jobject parent_cl = env->CallStaticObjectMethod(cl_cls, get_sys_cl);
    if (ClearException(env, "getSystemClassLoader") || parent_cl == nullptr) {
        LOGE("Failed to get system ClassLoader");
        return false;
    }

    jclass mem_cl_cls = env->FindClass("dalvik/system/InMemoryDexClassLoader");
    if (ClearException(env, "FindClass(InMemoryDexClassLoader)") || mem_cl_cls == nullptr) {
        LOGE("InMemoryDexClassLoader not found");
        return false;
    }
    jmethodID mem_cl_ctor = env->GetMethodID(
        mem_cl_cls, "<init>", "(Ljava/nio/ByteBuffer;Ljava/lang/ClassLoader;)V");
    if (ClearException(env, "GetMethodID(InMemoryDexClassLoader.<init>)") || mem_cl_ctor == nullptr) {
        return false;
    }
    jobject dex_loader = env->NewObject(mem_cl_cls, mem_cl_ctor, byte_buf, parent_cl);
    if (ClearException(env, "NewObject(InMemoryDexClassLoader)") || dex_loader == nullptr) {
        LOGE("Failed to construct InMemoryDexClassLoader");
        return false;
    }

    // Pin the ClassLoader globally so hook classes and static state are never GC'd.
    jobject global_loader = env->NewGlobalRef(dex_loader);
    TrustInMemoryDexClassLoader(env, global_loader);

    if (!RegisterBridgeNatives(env, global_loader)) {
        env->DeleteGlobalRef(global_loader);
        return false;
    }
    if (is_system_server) {
        RegisterSensorNatives(env, global_loader);
    }

    jclass entry_cls = LoadClassFromLoader(env, global_loader, "com.envspoofer.app.xposed.ZygiskEntry");
    if (entry_cls == nullptr) {
        LOGE("Failed to load ZygiskEntry");
        env->DeleteGlobalRef(global_loader);
        return false;
    }

    {
        std::lock_guard<std::mutex> lock(g_dex_mutex);
        g_active_dex_loader = global_loader;
    }

    if (is_system_server) {
        jmethodID mid = env->GetStaticMethodID(entry_cls, "onSystemServerReady", "(Ljava/lang/ClassLoader;)V");
        if (!ClearException(env, "GetStaticMethodID(onSystemServerReady)") && mid != nullptr) {
            env->CallStaticVoidMethod(entry_cls, mid, target_class_loader);
            ClearException(env, "ZygiskEntry.onSystemServerReady");
        }
    } else {
        jmethodID mid = env->GetStaticMethodID(
            entry_cls, "onAppReady", "(Ljava/lang/String;Ljava/lang/ClassLoader;)V");
        if (!ClearException(env, "GetStaticMethodID(onAppReady)") && mid != nullptr) {
            jstring proc_str = env->NewStringUTF(process_name.c_str());
            env->CallStaticVoidMethod(entry_cls, mid, proc_str, target_class_loader);
            env->DeleteLocalRef(proc_str);
            ClearException(env, "ZygiskEntry.onAppReady");
        }
    }
    env->DeleteLocalRef(entry_cls);
    return true;
}

void RunHotReloadWatcherLoop(
    JNIEnv* env,
    bool is_system_server,
    const std::string& process_name,
    jobject global_target_cl) {
    std::string last_token = ReadSmallTextFile(kHotReloadTokenPath);
    bool paused_by_kill_switch = false;
    LOGI("DEX Hot-Reload watcher active in %s (initialToken='%s')",
         process_name.c_str(), last_token.c_str());

    while (true) {
        ::usleep(1500 * 1000);  // 1.5s lightweight poll

        const bool disabled = IsDisableMarkerPresent();
        if (disabled) {
            if (!paused_by_kill_switch) {
                LOGI("Hot-Reload watcher (%s): disable_zygisk marker detected, pausing hooks live",
                     process_name.c_str());
                ShutdownActiveDexLoader(env);
                paused_by_kill_switch = true;
            }
            continue;
        }

        const std::string cur_token = ReadSmallTextFile(kHotReloadTokenPath);
        const bool token_changed = !cur_token.empty() && cur_token != last_token;
        if (!paused_by_kill_switch && !token_changed) {
            continue;
        }

        std::vector<uint8_t> new_dex;
        if (!ReadFileBytes(kHotReloadDexPath, new_dex, kMaxDexBytes) ||
            new_dex.size() < 112 || std::memcmp(new_dex.data(), "dex\n", 4) != 0) {
            LOGE("Hot-Reload watcher (%s): failed to read valid %s",
                 process_name.c_str(), kHotReloadDexPath);
            last_token = cur_token;
            continue;
        }

        LOGI("Hot-Reload watcher (%s): reloading classes.dex (%zu bytes, token='%s' -> '%s')",
             process_name.c_str(), new_dex.size(), last_token.c_str(), cur_token.c_str());
        ShutdownActiveDexLoader(env);
        if (BootstrapManagedHooks(env, std::move(new_dex), is_system_server, process_name, global_target_cl)) {
            size_t slot_count = 0;
            {
                std::lock_guard<std::mutex> lock(g_root_hooks_mutex);
                slot_count = g_root_hooks.size();
            }
            LOGI("DEX Hot-Reload succeeded in %s (token='%s', rootHookSlots=%zu)",
                 process_name.c_str(), cur_token.c_str(), slot_count);
            paused_by_kill_switch = false;
        } else {
            LOGE("DEX Hot-Reload failed in %s (token='%s')", process_name.c_str(), cur_token.c_str());
        }
        last_token = cur_token;
    }
}

void DeferredSystemServerWorker(JavaVM* jvm, std::vector<uint8_t>* dex_ptr) {
    std::unique_ptr<std::vector<uint8_t>> dex(dex_ptr);
    if (jvm == nullptr || !dex || dex->empty()) return;

    JNIEnv* env = nullptr;
    if (jvm->AttachCurrentThread(&env, nullptr) != JNI_OK || env == nullptr) {
        LOGE("DeferredSystemServerWorker: AttachCurrentThread failed");
        return;
    }

    jobject ss_cl = nullptr;
    for (int attempt = 0; attempt < 200; ++attempt) {
        ss_cl = FindSystemServerClassLoader(env);
        if (ss_cl != nullptr) break;
        ::usleep(100 * 1000);  // 100ms
    }

    if (ss_cl == nullptr) {
        LOGE("DeferredSystemServerWorker: timed out waiting for SystemServer ClassLoader");
        jvm->DetachCurrentThread();
        return;
    }

    // Extra settle margin so any concurrent postServerSpecialize / early forkSystemServer ART hooker
    // (e.g. zygisk_lsposed or libmitsuha_hooks.so) has 100% finished installing its stubs.
    ::usleep(300 * 1000);
    LOGI("DeferredSystemServerWorker: SystemServer ClassLoader ready, initializing LSPlant (dex=%zu bytes)",
         dex->size());
    jobject global_ss_cl = env->NewGlobalRef(ss_cl);
    env->DeleteLocalRef(ss_cl);

    if (BootstrapManagedHooks(env, std::move(*dex), /*is_system_server=*/true, "android", global_ss_cl)) {
        RunHotReloadWatcherLoop(env, /*is_system_server=*/true, "android", global_ss_cl);
    }
    env->DeleteGlobalRef(global_ss_cl);
    jvm->DetachCurrentThread();
}

void DeferredAppWorker(JavaVM* jvm, std::vector<uint8_t>* dex_ptr, std::string process_name) {
    std::unique_ptr<std::vector<uint8_t>> dex(dex_ptr);
    if (jvm == nullptr || !dex || dex->empty()) return;

    JNIEnv* env = nullptr;
    if (jvm->AttachCurrentThread(&env, nullptr) != JNI_OK || env == nullptr) {
        LOGE("DeferredAppWorker(%s): AttachCurrentThread failed", process_name.c_str());
        return;
    }

    jobject app_cl = nullptr;
    for (int attempt = 0; attempt < 200; ++attempt) {
        app_cl = FindCurrentAppClassLoader(env);
        if (app_cl != nullptr) break;
        ::usleep(100 * 1000);
    }

    if (app_cl == nullptr) {
        LOGE("DeferredAppWorker(%s): timed out waiting for Application ClassLoader", process_name.c_str());
        jvm->DetachCurrentThread();
        return;
    }

    ::usleep(250 * 1000);
    LOGI("DeferredAppWorker(%s): Application ClassLoader ready, initializing LSPlant (dex=%zu bytes)",
         process_name.c_str(), dex->size());
    jobject global_app_cl = env->NewGlobalRef(app_cl);
    env->DeleteLocalRef(app_cl);

    if (BootstrapManagedHooks(env, std::move(*dex), /*is_system_server=*/false, process_name, global_app_cl)) {
        RunHotReloadWatcherLoop(env, /*is_system_server=*/false, process_name, global_app_cl);
    }
    env->DeleteGlobalRef(global_app_cl);
    jvm->DetachCurrentThread();
}

void DeferredSelfMarkActiveWorker(JavaVM* jvm) {
    if (jvm == nullptr) return;
    JNIEnv* env = nullptr;
    if (jvm->AttachCurrentThread(&env, nullptr) != JNI_OK || env == nullptr) {
        return;
    }

    for (int attempt = 0; attempt < 250; ++attempt) {
        jobject app_cl = FindCurrentAppClassLoader(env);
        if (app_cl != nullptr) {
            jclass status_cls = LoadClassFromLoader(env, app_cl, "com.envspoofer.app.xposed.ModuleStatus");
            if (status_cls != nullptr) {
                jmethodID mark_mid = env->GetStaticMethodID(
                    status_cls, "markZygiskActive", "(Ljava/lang/String;)V");
                if (!ClearException(env, "SelfMark:GetStaticMethodID") && mark_mid != nullptr) {
                    jstring backend = env->NewStringUTF("Zygisk Next + LSPlant");
                    env->CallStaticVoidMethod(status_cls, mark_mid, backend);
                    env->DeleteLocalRef(backend);
                    ClearException(env, "SelfMark:markZygiskActive");
                    LOGI("Marked ModuleStatus active in com.envspoofer.app via JNI (no LSPlant needed)");
                }
                env->DeleteLocalRef(status_cls);
                env->DeleteLocalRef(app_cl);
                break;
            }
            env->DeleteLocalRef(app_cl);
        }
        ::usleep(15 * 1000);  // 15ms fast poll
    }

    jvm->DetachCurrentThread();
}

bool IsTargetAppProcess(const std::string& name) {
    return name == "com.android.phone" ||
           name == "com.android.bluetooth" ||
           name == "com.envspoofer.app";
}

class EnvSpooferZygiskModule : public zygisk::ModuleBase {
public:
    void onLoad(zygisk::Api* api, JNIEnv* env) override {
        api_ = api;
        env_ = env;
    }

    void preServerSpecialize(zygisk::ServerSpecializeArgs*) override {
        dex_bytes_ = FetchDexFromCompanion();
        if (dex_bytes_.empty()) {
            LOGI("preServerSpecialize: no DEX payload (disabled or missing)");
        }
    }

    void postServerSpecialize(const zygisk::ServerSpecializeArgs*) override {
        if (dex_bytes_.empty()) return;
        JavaVM* jvm = nullptr;
        if (env_->GetJavaVM(&jvm) != JNI_OK || jvm == nullptr) {
            LOGE("postServerSpecialize: GetJavaVM failed");
            return;
        }
        LOGI("postServerSpecialize: scheduling deferred system_server LSPlant bootstrap (dex=%zu bytes)",
             dex_bytes_.size());
        auto* heap_dex = new std::vector<uint8_t>(std::move(dex_bytes_));
        std::thread(DeferredSystemServerWorker, jvm, heap_dex).detach();
    }

    void preAppSpecialize(zygisk::AppSpecializeArgs* args) override {
        std::string proc_name;
        if (args != nullptr && args->nice_name != nullptr) {
            const char* chars = env_->GetStringUTFChars(args->nice_name, nullptr);
            if (chars != nullptr) {
                proc_name.assign(chars);
                env_->ReleaseStringUTFChars(args->nice_name, chars);
            }
        }
        if (!IsTargetAppProcess(proc_name)) {
            api_->setOption(zygisk::DLCLOSE_MODULE_LIBRARY);
            return;
        }
        target_process_ = std::move(proc_name);
        if (target_process_ == "com.envspoofer.app") {
            self_enabled_ = CheckEnabledFromCompanion();
            if (!self_enabled_) {
                api_->setOption(zygisk::DLCLOSE_MODULE_LIBRARY);
            }
            return;
        }
        dex_bytes_ = FetchDexFromCompanion();
        if (dex_bytes_.empty()) {
            api_->setOption(zygisk::DLCLOSE_MODULE_LIBRARY);
        }
    }

    void postAppSpecialize(const zygisk::AppSpecializeArgs*) override {
        if (target_process_.empty()) return;
        JavaVM* jvm = nullptr;
        if (env_->GetJavaVM(&jvm) != JNI_OK || jvm == nullptr) {
            LOGE("postAppSpecialize(%s): GetJavaVM failed", target_process_.c_str());
            return;
        }
        if (target_process_ == "com.envspoofer.app") {
            if (!self_enabled_) return;
            std::thread(DeferredSelfMarkActiveWorker, jvm).detach();
            return;
        }
        if (dex_bytes_.empty()) return;
        LOGI("postAppSpecialize: scheduling deferred bootstrap for %s (dex=%zu bytes)",
             target_process_.c_str(), dex_bytes_.size());
        auto* heap_dex = new std::vector<uint8_t>(std::move(dex_bytes_));
        std::thread(DeferredAppWorker, jvm, heap_dex, target_process_).detach();
    }

private:
    bool CheckEnabledFromCompanion() {
        int fd = api_->connectCompanion();
        if (fd < 0) return false;
        uint8_t cmd = kCmdCheckEnabled;
        uint8_t res = 0;
        if (WriteExact(fd, &cmd, sizeof(cmd))) {
            ReadExact(fd, &res, sizeof(res));
        }
        ::close(fd);
        return res == 1;
    }

    std::vector<uint8_t> FetchDexFromCompanion() {
        int fd = api_->connectCompanion();
        if (fd < 0) {
            LOGE("connectCompanion failed");
            return {};
        }
        std::vector<uint8_t> out;
        uint8_t cmd = kCmdGetDex;
        if (WriteExact(fd, &cmd, sizeof(cmd))) {
            uint32_t len = 0;
            if (ReadExact(fd, &len, sizeof(len)) && len >= 112 && len <= kMaxDexBytes) {
                out.resize(len);
                if (!ReadExact(fd, out.data(), len)) {
                    out.clear();
                }
            }
        }
        ::close(fd);
        return out;
    }

    zygisk::Api* api_ = nullptr;
    JNIEnv* env_ = nullptr;
    std::string target_process_;
    std::vector<uint8_t> dex_bytes_;
    bool self_enabled_ = false;
};

void CompanionHandler(int fd) {
    uint8_t cmd = 0;
    if (!ReadExact(fd, &cmd, sizeof(cmd))) {
        return;
    }
    if (cmd == kCmdCheckEnabled) {
        struct stat st{};
        const bool disabled = (::stat(kDisableMarkerPath, &st) == 0);
        const bool dex_ok = (!disabled && ::stat(kModuleDexPath, &st) == 0 && st.st_size >= 112);
        const uint8_t res = dex_ok ? 1u : 0u;
        WriteExact(fd, &res, sizeof(res));
        return;
    }
    if (cmd != kCmdGetDex) {
        return;
    }

    // Safety kill-switch: if /data/misc/envspoofer/disable_zygisk exists, return 0 bytes.
    struct stat st{};
    if (::stat(kDisableMarkerPath, &st) == 0) {
        uint32_t zero = 0;
        WriteExact(fd, &zero, sizeof(zero));
        return;
    }

    int dex_fd = ::open(kModuleDexPath, O_RDONLY | O_CLOEXEC);
    if (dex_fd < 0) {
        uint32_t zero = 0;
        WriteExact(fd, &zero, sizeof(zero));
        return;
    }

    struct stat dex_st{};
    if (::fstat(dex_fd, &dex_st) != 0 || dex_st.st_size < 112 ||
        static_cast<uint64_t>(dex_st.st_size) > kMaxDexBytes) {
        ::close(dex_fd);
        uint32_t zero = 0;
        WriteExact(fd, &zero, sizeof(zero));
        return;
    }

    const uint32_t len = static_cast<uint32_t>(dex_st.st_size);
    std::vector<uint8_t> buf(len);
    const bool ok = ReadExact(dex_fd, buf.data(), len);
    ::close(dex_fd);
    if (!ok) {
        uint32_t zero = 0;
        WriteExact(fd, &zero, sizeof(zero));
        return;
    }

    if (WriteExact(fd, &len, sizeof(len))) {
        WriteExact(fd, buf.data(), len);
    }
}

}  // namespace

REGISTER_ZYGISK_MODULE(EnvSpooferZygiskModule)
REGISTER_ZYGISK_COMPANION(CompanionHandler)
