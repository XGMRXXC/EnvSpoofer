#include <android/log.h>
#include <dlfcn.h>
#include <elf.h>
#include <jni.h>
#include <link.h>
#include <sys/mman.h>
#include <time.h>
#include <unistd.h>

#include <atomic>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <vector>

namespace {

constexpr const char* kTag = "EnvSpooferSensorHook";
constexpr const char* kSendEventsSym =
    "_ZN7android13SensorService21SensorEventConnection10sendEventsEPK15sensors_event_tmPS2_PKNS_2wpIKS1_EE";
constexpr const char* kGetOpPkgSym =
    "_ZNK7android13SensorService21SensorEventConnection16getOpPackageNameEv";
constexpr const char* kGetPkgSym =
    "_ZNK7android13SensorService21SensorEventConnection14getPackageNameEv";
constexpr const char* kHasSensorSym =
    "_ZNK7android13SensorService21SensorEventConnection9hasSensorEi";

constexpr uint32_t kJumpSlotType = 1026; // R_AARCH64_JUMP_SLOT

struct alignas(8) RawSensorEvent {
    int32_t version;
    int32_t sensor;
    int32_t type;
    int32_t reserved0;
    int64_t timestamp;
    float data[16];
    uint32_t flags;
    uint32_t reserved1[3];
};

static_assert(sizeof(RawSensorEvent) == 104, "RawSensorEvent size mismatch");
static_assert(offsetof(RawSensorEvent, type) == 8, "type offset mismatch");
static_assert(offsetof(RawSensorEvent, timestamp) == 16, "timestamp offset mismatch");
static_assert(offsetof(RawSensorEvent, data) == 24, "data offset mismatch");

constexpr int32_t kTypeAccel = 1;
constexpr int32_t kTypeMag = 2;
constexpr int32_t kTypeOrientation = 3;
constexpr int32_t kTypeGyro = 4;
constexpr int32_t kTypePressure = 6;
constexpr int32_t kTypeGravity = 9;
constexpr int32_t kTypeLinearAccel = 10;
constexpr int32_t kTypeRotVec = 11;
constexpr int32_t kTypeGameRotVec = 15;
constexpr int32_t kTypeStepDetector = 18;
constexpr int32_t kTypeStepCounter = 19;
constexpr int32_t kTypeGeomagRotVec = 20;
constexpr int8_t kStatusHigh = 3;

constexpr int kMaxPackages = 64;
constexpr int kMaxPkgLen = 96;
constexpr int kMaxProfiles = 16;
constexpr int kFloatsPerProfile = 21;
constexpr int kMaxStepHandles = 8;
constexpr int kMaxConnStepStates = 64;

struct SensorProfileData {
    float accel[3]{0.f, 0.f, 9.80665f};
    float gyro[3]{0.f, 0.f, 0.f};
    float mag[3]{0.f, 35.f, -35.f};
    float rotVec[5]{0.f, 0.f, 0.f, 1.f, 0.f};
    float orientation[3]{0.f, 0.f, 0.f};
    float linearAccel[3]{0.f, 0.f, 0.f};
    float pressureHpa = 1013.25f;
    uint64_t stepCount = 0;
    bool stepActive = false;
};

struct ConnStepState {
    void* conn = nullptr;
    bool initialized = false;
    uint64_t baseOffset = 0;
    uint64_t startProfileStepCount = 0;
    uint64_t lastDeliveredStepCount = 0;
    int64_t lastSeenBootNs = 0;
};

struct SensorSpoofFrame {
    bool applyToAll = false;
    int defaultProfileIndex = -1;
    int profileCount = 0;
    SensorProfileData profiles[kMaxProfiles]{};
    int allowCount = 0;
    char allowPkgs[kMaxPackages][kMaxPkgLen]{};
    int allowProfileIdx[kMaxPackages]{};
    int denyCount = 0;
    char denyPkgs[kMaxPackages][kMaxPkgLen]{};
    bool strictIsolation = false;
    bool strictAll = false;
    int strictAllowCount = 0;
    char strictAllowPkgs[kMaxPackages][kMaxPkgLen]{};
};

enum class SensorAction : uint8_t {
    kPass = 0,
    kSpoof = 1,
    kNeutralize = 2,
};

using SendEventsFn = int32_t (*)(
    void* conn,
    const RawSensorEvent* buffer,
    size_t count,
    RawSensorEvent* scratch,
    const void* mapFlush
);
using HasSensorFn = bool (*)(const void* conn, int32_t handle);

std::atomic<bool> g_installed{false};
std::atomic<bool> g_active{false};
std::atomic<bool> g_loggedFirstSpoof{false};
std::atomic<bool> g_loggedFirstStepSpoof{false};
std::atomic<uint64_t> g_lastRealStepBase{0};
std::mutex g_frameMutex;
SensorSpoofFrame g_frame{};

std::mutex g_stepMutex;
int32_t g_stepCounterHandles[kMaxStepHandles]{};
int g_stepCounterHandleCount = 0;
int32_t g_stepDetectorHandles[kMaxStepHandles]{};
int g_stepDetectorHandleCount = 0;
ConnStepState g_connStepStates[kMaxConnStepStates]{};

SendEventsFn g_origSendEvents = nullptr;
HasSensorFn g_hasSensorFn = nullptr;
uintptr_t g_opPkgOffset = 0;
uintptr_t g_pkgOffset = 0;
void** g_hookGotSlot = nullptr;
uintptr_t g_hookPageStart = 0;
size_t g_hookPageSize = 0;

struct DynamicMatch {
    uintptr_t base = 0;
    void** gotSlot = nullptr;
    void* getOpPkgFn = nullptr;
    void* getPkgFn = nullptr;
    void* hasSensorFn = nullptr;
};

int64_t currentBootTimeNs() {
    struct timespec ts{};
    if (clock_gettime(CLOCK_BOOTTIME, &ts) == 0) {
        return static_cast<int64_t>(ts.tv_sec) * 1000000000LL + static_cast<int64_t>(ts.tv_nsec);
    }
    return 0;
}

uintptr_t normalizePtr(uintptr_t val, uintptr_t base) {
    if (val == 0) return 0;
    return val < base ? (base + val) : val;
}

uint32_t gnuHash(const char* name) {
    uint32_t h = 5381u;
    for (const auto* p = reinterpret_cast<const unsigned char*>(name); *p != 0; ++p) {
        h = (h << 5) + h + *p;
    }
    return h;
}

uint32_t sysvHash(const char* name) {
    uint32_t h = 0;
    for (const auto* p = reinterpret_cast<const unsigned char*>(name); *p != 0; ++p) {
        h = (h << 4) + *p;
        const uint32_t g = h & 0xF0000000u;
        if (g != 0) h ^= (g >> 24);
        h &= ~g;
    }
    return h;
}

void* lookupGnuHash(
    uintptr_t base,
    const uint32_t* hdr,
    const ElfW(Sym)* symtab,
    const char* strtab,
    const char* targetName
) {
    if (hdr == nullptr || symtab == nullptr || strtab == nullptr || targetName == nullptr) {
        return nullptr;
    }
    const uint32_t nbuckets = hdr[0];
    const uint32_t symoffset = hdr[1];
    const uint32_t bloomSize = hdr[2];
    if (nbuckets == 0) return nullptr;

    const auto* bloom = reinterpret_cast<const uint64_t*>(hdr + 4);
    const auto* buckets = reinterpret_cast<const uint32_t*>(bloom + bloomSize);
    const uint32_t* chains = buckets + nbuckets;

    const uint32_t h = gnuHash(targetName);
    uint32_t idx = buckets[h % nbuckets];
    if (idx < symoffset) return nullptr;

    for (;; ++idx) {
        const uint32_t chainVal = chains[idx - symoffset];
        if ((chainVal & ~1u) == (h & ~1u)) {
            const ElfW(Sym)& sym = symtab[idx];
            if (sym.st_value != 0 && std::strcmp(strtab + sym.st_name, targetName) == 0) {
                return reinterpret_cast<void*>(base + sym.st_value);
            }
        }
        if ((chainVal & 1u) != 0) break;
    }
    return nullptr;
}

void* lookupSysvHash(
    uintptr_t base,
    const uint32_t* hdr,
    const ElfW(Sym)* symtab,
    const char* strtab,
    const char* targetName
) {
    if (hdr == nullptr || symtab == nullptr || strtab == nullptr || targetName == nullptr) {
        return nullptr;
    }
    const uint32_t nbucket = hdr[0];
    if (nbucket == 0) return nullptr;
    const uint32_t* buckets = hdr + 2;
    const uint32_t* chains = buckets + nbucket;
    const uint32_t h = sysvHash(targetName);
    for (uint32_t idx = buckets[h % nbucket]; idx != 0; idx = chains[idx]) {
        const ElfW(Sym)& sym = symtab[idx];
        if (sym.st_value != 0 && std::strcmp(strtab + sym.st_name, targetName) == 0) {
            return reinterpret_cast<void*>(base + sym.st_value);
        }
    }
    return nullptr;
}

int findDlPhdrCallback(struct dl_phdr_info* info, size_t /*size*/, void* data) {
    if (info == nullptr || info->dlpi_name == nullptr) return 0;
    const char* name = info->dlpi_name;
    const size_t len = std::strlen(name);
    const char* target = "libsensorservice.so";
    const size_t tlen = std::strlen(target);
    if (len < tlen || std::strcmp(name + len - tlen, target) != 0) {
        return 0;
    }

    const uintptr_t base = static_cast<uintptr_t>(info->dlpi_addr);
    const ElfW(Dyn)* dyn = nullptr;
    for (ElfW(Half) i = 0; i < info->dlpi_phnum; ++i) {
        const ElfW(Phdr)& ph = info->dlpi_phdr[i];
        if (ph.p_type == PT_DYNAMIC) {
            dyn = reinterpret_cast<const ElfW(Dyn)*>(base + ph.p_vaddr);
            break;
        }
    }
    if (dyn == nullptr) return 0;

    const char* strtab = nullptr;
    const ElfW(Sym)* symtab = nullptr;
    const ElfW(Rela)* jmprel = nullptr;
    const uint32_t* gnuHashHdr = nullptr;
    const uint32_t* sysvHashHdr = nullptr;
    size_t pltrelsz = 0;
    ElfW(Sxword) pltrelType = 0;

    for (const ElfW(Dyn)* d = dyn; d->d_tag != DT_NULL; ++d) {
        switch (d->d_tag) {
            case DT_STRTAB:
                strtab = reinterpret_cast<const char*>(normalizePtr(d->d_un.d_ptr, base));
                break;
            case DT_SYMTAB:
                symtab = reinterpret_cast<const ElfW(Sym)*>(normalizePtr(d->d_un.d_ptr, base));
                break;
            case DT_JMPREL:
                jmprel = reinterpret_cast<const ElfW(Rela)*>(normalizePtr(d->d_un.d_ptr, base));
                break;
            case DT_GNU_HASH:
                gnuHashHdr = reinterpret_cast<const uint32_t*>(normalizePtr(d->d_un.d_ptr, base));
                break;
            case DT_HASH:
                sysvHashHdr = reinterpret_cast<const uint32_t*>(normalizePtr(d->d_un.d_ptr, base));
                break;
            case DT_PLTRELSZ:
                pltrelsz = static_cast<size_t>(d->d_un.d_val);
                break;
            case DT_PLTREL:
                pltrelType = d->d_un.d_val;
                break;
            default:
                break;
        }
    }

    if (strtab == nullptr || symtab == nullptr || jmprel == nullptr || pltrelType != DT_RELA) {
        return 0;
    }

    auto* out = reinterpret_cast<DynamicMatch*>(data);
    out->base = base;
    if (gnuHashHdr != nullptr) {
        out->getOpPkgFn = lookupGnuHash(base, gnuHashHdr, symtab, strtab, kGetOpPkgSym);
        out->getPkgFn = lookupGnuHash(base, gnuHashHdr, symtab, strtab, kGetPkgSym);
        out->hasSensorFn = lookupGnuHash(base, gnuHashHdr, symtab, strtab, kHasSensorSym);
    } else if (sysvHashHdr != nullptr) {
        out->getOpPkgFn = lookupSysvHash(base, sysvHashHdr, symtab, strtab, kGetOpPkgSym);
        out->getPkgFn = lookupSysvHash(base, sysvHashHdr, symtab, strtab, kGetPkgSym);
        out->hasSensorFn = lookupSysvHash(base, sysvHashHdr, symtab, strtab, kHasSensorSym);
    }

    const size_t count = pltrelsz / sizeof(ElfW(Rela));
    for (size_t i = 0; i < count; ++i) {
        const ElfW(Rela)& r = jmprel[i];
        if (ELF64_R_TYPE(r.r_info) != kJumpSlotType) continue;
        const uint32_t symIdx = ELF64_R_SYM(r.r_info);
        const char* symName = strtab + symtab[symIdx].st_name;
        if (std::strcmp(symName, kSendEventsSym) == 0 ||
            std::strstr(symName, "SensorEventConnection10sendEventsE") != nullptr) {
            out->gotSlot = reinterpret_cast<void**>(base + r.r_offset);
            return 1;
        }
    }
    return 0;
}

uintptr_t probeAddX1X0Offset(void* fnAddr) {
    if (fnAddr == nullptr) return 0;
    const auto* insns = reinterpret_cast<const uint32_t*>(fnAddr);
    for (int i = 0; i < 6; ++i) {
        const uint32_t insn = insns[i];
        // AArch64: ADD X1, X0, #imm12 (, LSL #0) => sf=1(8) op=0 S=0 100010 sh=0 Rm/imm12 Rn=0 Rd=1
        if ((insn & 0xFFC003FFu) == 0x91000001u) {
            return static_cast<uintptr_t>((insn >> 10) & 0xFFFu);
        }
    }
    return 0;
}

bool readString16Ascii(const void* fieldPtr, char* out, size_t outSize) {
    if (fieldPtr == nullptr || outSize < 2) return false;
    const uintptr_t rawPtr = *reinterpret_cast<const uintptr_t*>(fieldPtr);
    if (rawPtr < 0x10000ULL) return false;
    const auto* s16 = reinterpret_cast<const char16_t*>(rawPtr);
    size_t i = 0;
    for (; i + 1 < outSize; ++i) {
        const char16_t ch = s16[i];
        if (ch == 0) break;
        if (ch < 0x20 || ch > 0x7E) return false;
        out[i] = static_cast<char>(ch);
    }
    out[i] = '\0';
    return i > 0;
}

bool readString8Ascii(const void* fieldPtr, char* out, size_t outSize) {
    if (fieldPtr == nullptr || outSize < 2) return false;
    const uintptr_t rawPtr = *reinterpret_cast<const uintptr_t*>(fieldPtr);
    if (rawPtr < 0x10000ULL) return false;
    const auto* s8 = reinterpret_cast<const char*>(rawPtr);
    size_t i = 0;
    for (; i + 1 < outSize; ++i) {
        const unsigned char ch = static_cast<unsigned char>(s8[i]);
        if (ch == 0) break;
        if (ch < 0x20 || ch > 0x7E) return false;
        out[i] = static_cast<char>(ch);
    }
    out[i] = '\0';
    return i > 0;
}

bool resolveConnPackage(void* conn, char* out, size_t outSize) {
    if (conn == nullptr) return false;
    const auto* base = reinterpret_cast<const uint8_t*>(conn);
    if (g_opPkgOffset >= 0x40 && g_opPkgOffset <= 0x400) {
        if (readString16Ascii(base + g_opPkgOffset, out, outSize) && std::strchr(out, '.') != nullptr) {
            return true;
        }
    }
    if (g_pkgOffset >= 0x40 && g_pkgOffset <= 0x400) {
        if (readString8Ascii(base + g_pkgOffset, out, outSize) && std::strchr(out, '.') != nullptr) {
            return true;
        }
    }
    return false;
}

bool isIgnoredSystemPackage(const char* pkg) {
    if (pkg[0] == '\0') return true;
    return std::strcmp(pkg, "android") == 0 ||
           std::strcmp(pkg, "com.envspoofer.app") == 0 ||
           std::strcmp(pkg, "com.android.systemui") == 0;
}

int indexOfPkg(const char list[kMaxPackages][kMaxPkgLen], int count, const char* pkg) {
    for (int i = 0; i < count; ++i) {
        if (std::strcmp(list[i], pkg) == 0) return i;
    }
    return -1;
}

bool listContains(const char list[kMaxPackages][kMaxPkgLen], int count, const char* pkg) {
    return indexOfPkg(list, count, pkg) >= 0;
}

bool isSpoofableSensorType(int32_t type) {
    switch (type) {
        case kTypeAccel:
        case kTypeMag:
        case kTypeOrientation:
        case kTypeGyro:
        case kTypePressure:
        case kTypeGravity:
        case kTypeLinearAccel:
        case kTypeRotVec:
        case kTypeGameRotVec:
        case kTypeStepDetector:
        case kTypeStepCounter:
        case kTypeGeomagRotVec:
            return true;
        default:
            return false;
    }
}

uint64_t readStepCounterValue(const RawSensorEvent& ev) {
    uint64_t v = 0;
    std::memcpy(&v, ev.data, sizeof(uint64_t));
    return v;
}

void writeStepCounterValue(RawSensorEvent* ev, uint64_t steps) {
    std::memset(ev->data, 0, sizeof(ev->data));
    std::memcpy(ev->data, &steps, sizeof(uint64_t));
}

struct StepInjectionPlan {
    uint64_t reportedSteps = 0;
    uint64_t deltaSteps = 0;
    int32_t counterHandles[kMaxStepHandles]{};
    int counterHandleCount = 0;
    int32_t detectorHandles[kMaxStepHandles]{};
    int detectorHandleCount = 0;
};

StepInjectionPlan prepareStepInjection(
    void* conn,
    const SensorProfileData& data,
    SensorAction action,
    int64_t nowNs
) {
    StepInjectionPlan plan{};
    std::lock_guard<std::mutex> lock(g_stepMutex);
    plan.counterHandleCount = g_stepCounterHandleCount;
    for (int i = 0; i < g_stepCounterHandleCount; ++i) {
        plan.counterHandles[i] = g_stepCounterHandles[i];
    }
    plan.detectorHandleCount = g_stepDetectorHandleCount;
    for (int i = 0; i < g_stepDetectorHandleCount; ++i) {
        plan.detectorHandles[i] = g_stepDetectorHandles[i];
    }

    int slot = -1;
    int oldestSlot = 0;
    int64_t oldestTs = g_connStepStates[0].lastSeenBootNs;
    for (int i = 0; i < kMaxConnStepStates; ++i) {
        if (g_connStepStates[i].conn == conn) {
            slot = i;
            break;
        }
        if (g_connStepStates[i].conn == nullptr && slot < 0) {
            slot = i;
        }
        if (g_connStepStates[i].lastSeenBootNs < oldestTs) {
            oldestTs = g_connStepStates[i].lastSeenBootNs;
            oldestSlot = i;
        }
    }
    if (slot < 0) {
        slot = oldestSlot;
        g_connStepStates[slot] = ConnStepState{};
    }
    ConnStepState& st = g_connStepStates[slot];
    // Reset stale slot if conn address was reused after >30s idle.
    if (st.conn == conn && st.initialized && nowNs > 0 && st.lastSeenBootNs > 0 &&
        (nowNs - st.lastSeenBootNs) > 30000000000LL) {
        st = ConnStepState{};
    }
    st.conn = conn;
    st.lastSeenBootNs = nowNs;

    if (!st.initialized) {
        st.initialized = true;
        st.baseOffset = g_lastRealStepBase.load(std::memory_order_acquire);
        st.startProfileStepCount = data.stepCount;
        st.lastDeliveredStepCount = data.stepCount;
    }

    if (action == SensorAction::kNeutralize || !data.stepActive) {
        const uint64_t elapsed = (st.lastDeliveredStepCount >= st.startProfileStepCount)
            ? (st.lastDeliveredStepCount - st.startProfileStepCount)
            : 0ULL;
        plan.reportedSteps = st.baseOffset + elapsed;
        plan.deltaSteps = 0;
        return plan;
    }

    if (data.stepCount < st.startProfileStepCount) {
        // Profile restarted; keep reportedSteps monotonic by folding previous progress into baseOffset.
        const uint64_t prevElapsed = (st.lastDeliveredStepCount >= st.startProfileStepCount)
            ? (st.lastDeliveredStepCount - st.startProfileStepCount)
            : 0ULL;
        st.baseOffset += prevElapsed;
        st.startProfileStepCount = data.stepCount;
        st.lastDeliveredStepCount = data.stepCount;
    }

    if (data.stepCount > st.lastDeliveredStepCount) {
        plan.deltaSteps = data.stepCount - st.lastDeliveredStepCount;
        st.lastDeliveredStepCount = data.stepCount;
    }
    plan.reportedSteps = st.baseOffset + (st.lastDeliveredStepCount - st.startProfileStepCount);
    return plan;
}

void emitSyntheticStepEventsIfNeeded(
    void* conn,
    const char* pkg,
    const StepInjectionPlan& plan,
    bool alreadySentCounterInBatch,
    int64_t nowNs,
    RawSensorEvent* scratch,
    const void* mapFlush
) {
    if (plan.deltaSteps == 0 || g_hasSensorFn == nullptr) return;
    if (plan.counterHandleCount == 0 && plan.detectorHandleCount == 0) return;

    RawSensorEvent stepBuf[8]{};
    size_t extraCount = 0;

    // Emit synthetic TYPE_STEP_DETECTOR pulses (cap to 3 per batch to avoid burst spikes).
    const uint64_t detectorPulses = plan.deltaSteps > 3ULL ? 3ULL : plan.deltaSteps;
    for (int i = 0; i < plan.detectorHandleCount && extraCount < 7; ++i) {
        const int32_t h = plan.detectorHandles[i];
        if (h < 0 || !g_hasSensorFn(conn, h)) continue;
        for (uint64_t p = 0; p < detectorPulses && extraCount < 7; ++p) {
            RawSensorEvent& ev = stepBuf[extraCount++];
            ev.version = static_cast<int32_t>(sizeof(RawSensorEvent));
            ev.sensor = h;
            ev.type = kTypeStepDetector;
            ev.timestamp = nowNs - static_cast<int64_t>(detectorPulses - 1ULL - p) * 5000000LL;
            ev.data[0] = 1.0f;
        }
    }

    // Emit synthetic TYPE_STEP_COUNTER reading (uint64_t in u64.step_counter at data[0..1]).
    if (!alreadySentCounterInBatch) {
        for (int i = 0; i < plan.counterHandleCount && extraCount < 8; ++i) {
            const int32_t h = plan.counterHandles[i];
            if (h < 0 || !g_hasSensorFn(conn, h)) continue;
            RawSensorEvent& ev = stepBuf[extraCount++];
            ev.version = static_cast<int32_t>(sizeof(RawSensorEvent));
            ev.sensor = h;
            ev.type = kTypeStepCounter;
            ev.timestamp = nowNs;
            writeStepCounterValue(&ev, plan.reportedSteps);
        }
    }

    if (extraCount > 0) {
        bool expected = false;
        if (g_loggedFirstStepSpoof.compare_exchange_strong(expected, true)) {
            __android_log_print(
                ANDROID_LOG_INFO,
                kTag,
                "First synthetic hardware step batch for %s (extra=%zu, steps=%llu, delta=%llu)",
                pkg,
                extraCount,
                static_cast<unsigned long long>(plan.reportedSteps),
                static_cast<unsigned long long>(plan.deltaSteps)
            );
        }
        g_origSendEvents(conn, stepBuf, extraCount, scratch, mapFlush);
    }
}

SensorAction resolveActionForPackage(const char* pkg, SensorSpoofFrame* outNeutralOrSpoofFrame, SensorProfileData* outData) {
    std::lock_guard<std::mutex> lock(g_frameMutex);
    const auto& frame = *outNeutralOrSpoofFrame;
    const int allowIdx = indexOfPkg(frame.allowPkgs, frame.allowCount, pkg);
    if (allowIdx >= 0) {
        const int pIdx = frame.allowProfileIdx[allowIdx];
        if (pIdx >= 0 && pIdx < frame.profileCount) {
            *outData = frame.profiles[pIdx];
            return SensorAction::kSpoof;
        }
        return frame.strictIsolation ? SensorAction::kNeutralize : SensorAction::kPass;
    }
    if (listContains(frame.denyPkgs, frame.denyCount, pkg)) {
        return SensorAction::kPass;
    }
    if (frame.strictIsolation && listContains(frame.strictAllowPkgs, frame.strictAllowCount, pkg)) {
        return SensorAction::kNeutralize;
    }
    if (frame.applyToAll && frame.defaultProfileIndex >= 0 && frame.defaultProfileIndex < frame.profileCount) {
        *outData = frame.profiles[frame.defaultProfileIndex];
        return SensorAction::kSpoof;
    }
    if (frame.strictIsolation && frame.strictAll) {
        return SensorAction::kNeutralize;
    }
    return SensorAction::kPass;
}

void applySpoofToEvent(
    const SensorProfileData& data,
    RawSensorEvent* ev,
    uint64_t reportedSteps,
    bool* outHasStepCounter
) {
    switch (ev->type) {
        case kTypeAccel:
            ev->data[0] = data.accel[0];
            ev->data[1] = data.accel[1];
            ev->data[2] = data.accel[2];
            reinterpret_cast<int8_t*>(&ev->data[3])[0] = kStatusHigh;
            break;
        case kTypeGravity:
            ev->data[0] = data.accel[0] - data.linearAccel[0];
            ev->data[1] = data.accel[1] - data.linearAccel[1];
            ev->data[2] = data.accel[2] - data.linearAccel[2];
            reinterpret_cast<int8_t*>(&ev->data[3])[0] = kStatusHigh;
            break;
        case kTypeGyro:
            ev->data[0] = data.gyro[0];
            ev->data[1] = data.gyro[1];
            ev->data[2] = data.gyro[2];
            reinterpret_cast<int8_t*>(&ev->data[3])[0] = kStatusHigh;
            break;
        case kTypePressure:
            ev->data[0] = data.pressureHpa;
            reinterpret_cast<int8_t*>(&ev->data[3])[0] = kStatusHigh;
            break;
        case kTypeMag:
            ev->data[0] = data.mag[0];
            ev->data[1] = data.mag[1];
            ev->data[2] = data.mag[2];
            reinterpret_cast<int8_t*>(&ev->data[3])[0] = kStatusHigh;
            break;
        case kTypeOrientation:
            ev->data[0] = data.orientation[0];
            ev->data[1] = data.orientation[1];
            ev->data[2] = data.orientation[2];
            reinterpret_cast<int8_t*>(&ev->data[3])[0] = kStatusHigh;
            break;
        case kTypeLinearAccel:
            ev->data[0] = data.linearAccel[0];
            ev->data[1] = data.linearAccel[1];
            ev->data[2] = data.linearAccel[2];
            reinterpret_cast<int8_t*>(&ev->data[3])[0] = kStatusHigh;
            break;
        case kTypeRotVec:
        case kTypeGameRotVec:
        case kTypeGeomagRotVec:
            ev->data[0] = data.rotVec[0];
            ev->data[1] = data.rotVec[1];
            ev->data[2] = data.rotVec[2];
            ev->data[3] = data.rotVec[3];
            ev->data[4] = data.rotVec[4];
            break;
        case kTypeStepCounter:
            writeStepCounterValue(ev, reportedSteps);
            if (outHasStepCounter != nullptr) *outHasStepCounter = true;
            break;
        case kTypeStepDetector:
            ev->data[0] = 1.0f;
            break;
        default:
            break;
    }
}

int32_t hookSendEvents(
    void* conn,
    const RawSensorEvent* buffer,
    size_t count,
    RawSensorEvent* scratch,
    const void* mapFlush
) {
    if (buffer != nullptr && count > 0) {
        for (size_t i = 0; i < count; ++i) {
            if (buffer[i].type == kTypeStepCounter) {
                const uint64_t realSteps = readStepCounterValue(buffer[i]);
                uint64_t prev = g_lastRealStepBase.load(std::memory_order_relaxed);
                while (realSteps > prev &&
                       !g_lastRealStepBase.compare_exchange_weak(
                           prev, realSteps, std::memory_order_release, std::memory_order_relaxed)) {
                }
            }
        }
    }

    if (!g_active.load(std::memory_order_acquire) || buffer == nullptr || count == 0) {
        return g_origSendEvents(conn, buffer, count, scratch, mapFlush);
    }

    char pkg[kMaxPkgLen]{};
    if (!resolveConnPackage(conn, pkg, sizeof(pkg)) || isIgnoredSystemPackage(pkg)) {
        return g_origSendEvents(conn, buffer, count, scratch, mapFlush);
    }

    SensorProfileData data{};
    const SensorAction action = resolveActionForPackage(pkg, &g_frame, &data);
    if (action == SensorAction::kPass) {
        return g_origSendEvents(conn, buffer, count, scratch, mapFlush);
    }
    if (action == SensorAction::kNeutralize) {
        data = SensorProfileData{};
    }

    const int64_t nowNs = currentBootTimeNs();
    const StepInjectionPlan stepPlan = prepareStepInjection(conn, data, action, nowNs);

    bool anySpoofable = false;
    int32_t firstMatchedType = 0;
    for (size_t i = 0; i < count; ++i) {
        if (isSpoofableSensorType(buffer[i].type)) {
            anySpoofable = true;
            firstMatchedType = buffer[i].type;
            break;
        }
    }

    if (!anySpoofable) {
        const int32_t rc = g_origSendEvents(conn, buffer, count, scratch, mapFlush);
        if (action == SensorAction::kSpoof && data.stepActive) {
            emitSyntheticStepEventsIfNeeded(conn, pkg, stepPlan, false, nowNs, scratch, mapFlush);
        }
        return rc;
    }

    bool sentStepCounterInBatch = false;
    int32_t rc = 0;
    if (count <= 64) {
        RawSensorEvent localBuf[64];
        size_t outCount = 0;
        for (size_t i = 0; i < count; ++i) {
            // Suppress real step detector pulses when spoofing/neutralizing so only synthetic cadence drives steps.
            if (buffer[i].type == kTypeStepDetector &&
                (action == SensorAction::kNeutralize || data.stepActive)) {
                continue;
            }
            localBuf[outCount] = buffer[i];
            if (isSpoofableSensorType(localBuf[outCount].type)) {
                applySpoofToEvent(data, &localBuf[outCount], stepPlan.reportedSteps, &sentStepCounterInBatch);
            }
            ++outCount;
        }
        bool expected = false;
        if (g_loggedFirstSpoof.compare_exchange_strong(expected, true)) {
            __android_log_print(
                ANDROID_LOG_INFO,
                kTag,
                "First spoofed sensor batch for %s (type=%d, count=%zu, action=%d)",
                pkg,
                firstMatchedType,
                outCount,
                static_cast<int>(action)
            );
        }
        if (outCount > 0) {
            rc = g_origSendEvents(conn, localBuf, outCount, scratch, mapFlush);
        }
    } else {
        std::vector<RawSensorEvent> heapBuf;
        heapBuf.reserve(count);
        for (size_t i = 0; i < count; ++i) {
            if (buffer[i].type == kTypeStepDetector &&
                (action == SensorAction::kNeutralize || data.stepActive)) {
                continue;
            }
            RawSensorEvent ev = buffer[i];
            if (isSpoofableSensorType(ev.type)) {
                applySpoofToEvent(data, &ev, stepPlan.reportedSteps, &sentStepCounterInBatch);
            }
            heapBuf.push_back(ev);
        }
        if (!heapBuf.empty()) {
            rc = g_origSendEvents(conn, heapBuf.data(), heapBuf.size(), scratch, mapFlush);
        }
    }

    if (action == SensorAction::kSpoof && data.stepActive) {
        emitSyntheticStepEventsIfNeeded(conn, pkg, stepPlan, sentStepCounterInBatch, nowNs, scratch, mapFlush);
    }
    return rc;
}

int uninstallHookInternal() {
    if (!g_installed.exchange(false, std::memory_order_acq_rel)) {
        return 0;
    }
    g_active.store(false, std::memory_order_release);
    if (g_hookGotSlot != nullptr && g_hookPageStart != 0 && g_hookPageSize != 0) {
        if (mprotect(
                reinterpret_cast<void*>(g_hookPageStart),
                g_hookPageSize,
                PROT_READ | PROT_WRITE
            ) == 0) {
            __atomic_store_n(
                g_hookGotSlot,
                reinterpret_cast<void*>(g_origSendEvents),
                __ATOMIC_RELEASE
            );
            mprotect(
                reinterpret_cast<void*>(g_hookPageStart),
                g_hookPageSize,
                PROT_READ
            );
        }
        g_hookGotSlot = nullptr;
        g_hookPageStart = 0;
        g_hookPageSize = 0;
    }
    return 0;
}

int installHookInternal() {
    if (g_installed.load(std::memory_order_acquire)) {
        return 0;
    }

    DynamicMatch match{};
    dl_iterate_phdr(findDlPhdrCallback, &match);
    if (match.base == 0) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "libsensorservice.so not found in process");
        return -1;
    }
    if (match.gotSlot == nullptr || *match.gotSlot == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "sendEvents GOT slot not found");
        return -2;
    }

    g_opPkgOffset = probeAddX1X0Offset(match.getOpPkgFn);
    g_pkgOffset = probeAddX1X0Offset(match.getPkgFn);
    g_hasSensorFn = reinterpret_cast<HasSensorFn>(match.hasSensorFn);
    if ((g_opPkgOffset == 0 && g_pkgOffset == 0) || g_hasSensorFn == nullptr) {
        void* handle = dlopen("libsensorservice.so", RTLD_NOLOAD | RTLD_NOW);
        if (handle != nullptr) {
            if (g_opPkgOffset == 0) g_opPkgOffset = probeAddX1X0Offset(dlsym(handle, kGetOpPkgSym));
            if (g_pkgOffset == 0) g_pkgOffset = probeAddX1X0Offset(dlsym(handle, kGetPkgSym));
            if (g_hasSensorFn == nullptr) {
                g_hasSensorFn = reinterpret_cast<HasSensorFn>(dlsym(handle, kHasSensorSym));
            }
            dlclose(handle);
        }
    }
    if (g_opPkgOffset == 0 && g_pkgOffset == 0) {
        __android_log_print(
            ANDROID_LOG_ERROR,
            kTag,
            "Failed to resolve SensorEventConnection package offset"
        );
        return -4;
    }

    const long pageSize = sysconf(_SC_PAGESIZE);
    const uintptr_t slotAddr = reinterpret_cast<uintptr_t>(match.gotSlot);
    const uintptr_t pageStart = slotAddr & ~(static_cast<uintptr_t>(pageSize) - 1ULL);
    if (mprotect(reinterpret_cast<void*>(pageStart), static_cast<size_t>(pageSize), PROT_READ | PROT_WRITE) != 0) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "mprotect(RW) failed for GOT slot");
        return -3;
    }

    g_origSendEvents = reinterpret_cast<SendEventsFn>(*match.gotSlot);
    g_hookGotSlot = match.gotSlot;
    g_hookPageStart = pageStart;
    g_hookPageSize = static_cast<size_t>(pageSize);
    __atomic_store_n(match.gotSlot, reinterpret_cast<void*>(&hookSendEvents), __ATOMIC_RELEASE);
    mprotect(reinterpret_cast<void*>(pageStart), static_cast<size_t>(pageSize), PROT_READ);

    g_installed.store(true, std::memory_order_release);
    __android_log_print(
        ANDROID_LOG_INFO,
        kTag,
        "Installed SensorService GOT hook (opOff=0x%lx pkgOff=0x%lx hasSensor=%d)",
        static_cast<unsigned long>(g_opPkgOffset),
        static_cast<unsigned long>(g_pkgOffset),
        g_hasSensorFn != nullptr ? 1 : 0
    );
    return 0;
}

int copyStringArray(JNIEnv* env, jobjectArray arr, char out[kMaxPackages][kMaxPkgLen]) {
    if (arr == nullptr) return 0;
    const jsize n = env->GetArrayLength(arr);
    int written = 0;
    for (jsize i = 0; i < n && written < kMaxPackages; ++i) {
        auto jstr = reinterpret_cast<jstring>(env->GetObjectArrayElement(arr, i));
        if (jstr == nullptr) continue;
        const char* chars = env->GetStringUTFChars(jstr, nullptr);
        if (chars != nullptr) {
            std::strncpy(out[written], chars, kMaxPkgLen - 1);
            out[written][kMaxPkgLen - 1] = '\0';
            if (out[written][0] != '\0') {
                ++written;
            }
            env->ReleaseStringUTFChars(jstr, chars);
        }
        env->DeleteLocalRef(jstr);
    }
    return written;
}

int copyAllowArray(
    JNIEnv* env,
    jobjectArray arr,
    jintArray idxArr,
    char outPkgs[kMaxPackages][kMaxPkgLen],
    int outIndices[kMaxPackages]
) {
    if (arr == nullptr || idxArr == nullptr) return 0;
    const jsize n = env->GetArrayLength(arr);
    const jsize nIdx = env->GetArrayLength(idxArr);
    const jsize limit = n < nIdx ? n : nIdx;
    jint rawIdx[kMaxPackages]{};
    const jsize readIdxCount = limit < kMaxPackages ? limit : kMaxPackages;
    if (readIdxCount > 0) {
        env->GetIntArrayRegion(idxArr, 0, readIdxCount, rawIdx);
    }
    int written = 0;
    for (jsize i = 0; i < limit && written < kMaxPackages; ++i) {
        auto jstr = reinterpret_cast<jstring>(env->GetObjectArrayElement(arr, i));
        if (jstr == nullptr) continue;
        const char* chars = env->GetStringUTFChars(jstr, nullptr);
        if (chars != nullptr) {
            std::strncpy(outPkgs[written], chars, kMaxPkgLen - 1);
            outPkgs[written][kMaxPkgLen - 1] = '\0';
            if (outPkgs[written][0] != '\0') {
                outIndices[written] = static_cast<int>(rawIdx[i]);
                ++written;
            }
            env->ReleaseStringUTFChars(jstr, chars);
        }
        env->DeleteLocalRef(jstr);
    }
    return written;
}

} // namespace

extern "C" {

__attribute__((visibility("default")))
JNIEXPORT jint JNICALL
Java_com_envspoofer_app_xposed_NativeSensorHook_nativeInstall(JNIEnv* /*env*/, jclass /*clazz*/) {
    return installHookInternal();
}

__attribute__((visibility("default")))
JNIEXPORT jint JNICALL
Java_com_envspoofer_app_xposed_NativeSensorHook_nativeUninstall(JNIEnv* /*env*/, jclass /*clazz*/) {
    return uninstallHookInternal();
}

__attribute__((visibility("default")))
JNIEXPORT void JNICALL
Java_com_envspoofer_app_xposed_NativeSensorHook_nativeSetStepHandles(
    JNIEnv* env,
    jclass /*clazz*/,
    jintArray counterHandles,
    jintArray detectorHandles
) {
    std::lock_guard<std::mutex> lock(g_stepMutex);
    g_stepCounterHandleCount = 0;
    if (counterHandles != nullptr) {
        const jsize n = env->GetArrayLength(counterHandles);
        const int take = n > kMaxStepHandles ? kMaxStepHandles : static_cast<int>(n);
        if (take > 0) {
            jint tmp[kMaxStepHandles]{};
            env->GetIntArrayRegion(counterHandles, 0, take, tmp);
            for (int i = 0; i < take; ++i) {
                g_stepCounterHandles[i] = static_cast<int32_t>(tmp[i]);
            }
            g_stepCounterHandleCount = take;
        }
    }
    g_stepDetectorHandleCount = 0;
    if (detectorHandles != nullptr) {
        const jsize n = env->GetArrayLength(detectorHandles);
        const int take = n > kMaxStepHandles ? kMaxStepHandles : static_cast<int>(n);
        if (take > 0) {
            jint tmp[kMaxStepHandles]{};
            env->GetIntArrayRegion(detectorHandles, 0, take, tmp);
            for (int i = 0; i < take; ++i) {
                g_stepDetectorHandles[i] = static_cast<int32_t>(tmp[i]);
            }
            g_stepDetectorHandleCount = take;
        }
    }
    __android_log_print(
        ANDROID_LOG_INFO,
        kTag,
        "Registered step sensor handles: counter=%d detector=%d",
        g_stepCounterHandleCount,
        g_stepDetectorHandleCount
    );
}

__attribute__((visibility("default")))
JNIEXPORT void JNICALL
Java_com_envspoofer_app_xposed_NativeSensorHook_nativeUpdateState(
    JNIEnv* env,
    jclass /*clazz*/,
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
    jobjectArray strictAllowPackages
) {
    if (active == JNI_FALSE) {
        g_active.store(false, std::memory_order_release);
        g_loggedFirstSpoof.store(false, std::memory_order_release);
        g_loggedFirstStepSpoof.store(false, std::memory_order_release);
        return;
    }

    SensorSpoofFrame next{};
    next.applyToAll = (applyToAll == JNI_TRUE);
    next.defaultProfileIndex = static_cast<int>(defaultProfileIndex);
    int safeCount = static_cast<int>(profileCount);
    if (safeCount < 0) safeCount = 0;
    if (safeCount > kMaxProfiles) safeCount = kMaxProfiles;
    next.profileCount = safeCount;

    if (safeCount > 0 && packedProfiles != nullptr) {
        const jsize totalFloats = env->GetArrayLength(packedProfiles);
        const int maxReadable = static_cast<int>(totalFloats) / kFloatsPerProfile;
        if (maxReadable < next.profileCount) {
            next.profileCount = maxReadable;
        }
        if (next.profileCount > 0) {
            float tmp[kMaxProfiles * kFloatsPerProfile]{};
            env->GetFloatArrayRegion(packedProfiles, 0, next.profileCount * kFloatsPerProfile, tmp);
            jlong tmpSteps[kMaxProfiles]{};
            jboolean tmpStepAct[kMaxProfiles]{};
            const int stepCountLen = (profileStepCounts != nullptr)
                ? static_cast<int>(env->GetArrayLength(profileStepCounts))
                : 0;
            const int stepActLen = (profileStepActive != nullptr)
                ? static_cast<int>(env->GetArrayLength(profileStepActive))
                : 0;
            if (stepCountLen > 0) {
                const int n = stepCountLen < next.profileCount ? stepCountLen : next.profileCount;
                env->GetLongArrayRegion(profileStepCounts, 0, n, tmpSteps);
            }
            if (stepActLen > 0) {
                const int n = stepActLen < next.profileCount ? stepActLen : next.profileCount;
                env->GetBooleanArrayRegion(profileStepActive, 0, n, tmpStepAct);
            }
            for (int p = 0; p < next.profileCount; ++p) {
                const float* base = tmp + (p * kFloatsPerProfile);
                std::memcpy(next.profiles[p].accel, base + 0, sizeof(float) * 3);
                std::memcpy(next.profiles[p].gyro, base + 3, sizeof(float) * 3);
                std::memcpy(next.profiles[p].mag, base + 6, sizeof(float) * 3);
                std::memcpy(next.profiles[p].rotVec, base + 9, sizeof(float) * 5);
                std::memcpy(next.profiles[p].orientation, base + 14, sizeof(float) * 3);
                std::memcpy(next.profiles[p].linearAccel, base + 17, sizeof(float) * 3);
                next.profiles[p].pressureHpa = base[20];
                next.profiles[p].stepCount = (p < stepCountLen && tmpSteps[p] > 0)
                    ? static_cast<uint64_t>(tmpSteps[p])
                    : 0ULL;
                next.profiles[p].stepActive = (p < stepActLen) && (tmpStepAct[p] == JNI_TRUE);
            }
        }
    }

    next.allowCount = copyAllowArray(env, allowPackages, allowProfileIndices, next.allowPkgs, next.allowProfileIdx);
    next.denyCount = copyStringArray(env, denyPackages, next.denyPkgs);
    next.strictIsolation = (strictIsolation == JNI_TRUE);
    next.strictAll = (strictAll == JNI_TRUE);
    next.strictAllowCount = copyStringArray(env, strictAllowPackages, next.strictAllowPkgs);

    {
        std::lock_guard<std::mutex> lock(g_frameMutex);
        g_frame = next;
    }

    g_active.store(true, std::memory_order_release);
}

} // extern "C"
