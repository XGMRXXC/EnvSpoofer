-keepattributes Signature, InnerClasses, EnclosingMethod, *Annotation*

-keep class com.envspoofer.app.xposed.** { *; }
-keepclassmembers class com.envspoofer.app.xposed.** { *; }
-keepclassmembers class com.envspoofer.app.xposed.ZygiskHookBridge$LsplantHooker {
    public java.lang.Object callback(java.lang.Object[]);
}
-keep class com.envspoofer.app.model.** { *; }
-keepclassmembers class com.envspoofer.app.model.** { *; }
-keep class com.envspoofer.app.root.RootSensorDaemon { *; }

-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

-keep class org.lsposed.hiddenapibypass.** { *; }
-keep class io.github.neoruaa.glasmio.glass.LiquidMenuNativeField { *; }

-dontwarn org.lsposed.hiddenapibypass.**
