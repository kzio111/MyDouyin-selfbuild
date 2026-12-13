# Entry class must survive R8 and the java_init.list resource must be rewritten accordingly.
-dontwarn io.github.libxposed.annotation.**
-adaptresourcefilecontents META-INF/xposed/java_init.list
-keep,allowoptimization,allowobfuscation public class * extends io.github.libxposed.api.XposedModule {
    public <init>();
}
-keep class com.yq.dyprobe.ProbeModule { *; }
