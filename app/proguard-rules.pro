# Keep only the framework-instantiated entry point classes and constructors.
# R8 can still optimize and obfuscate their private implementation details.
-keep public class com.vi.keyboa.MainActivity {
    public <init>();
}
-keep public class com.vi.keyboa.VietIme {
    public <init>();
}

-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
    public static int wtf(...);
}
