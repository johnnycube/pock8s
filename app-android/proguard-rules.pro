# Release hygiene (security review, finding 24): no android.util.Log call survives R8, so a stray
# debug line cannot leak a host name, a token or an object into logcat on a user's device.
# R8 drops a call only when its return value is unused, which is always the case for Log calls.
# Argument expressions without side effects (string templates) are removed with the call.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
    public static int wtf(...);
    public static int println(...);
}

# Code guarded by Log.isLoggable(...) becomes dead and is removed with it.
-assumevalues class android.util.Log {
    public static boolean isLoggable(java.lang.String, int) return false;
}
