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

# No keep rule of its own for the libraries of the connection. R8 follows what the code calls, so a rule is needed only for
# what is found by name at run time, and here that is covered by the rules the libraries ship and R8 applies by itself:
# OkHttp's (okhttp-android), Ktor's (ktor-utils: its engines by ServiceLoader, though kube-kmp hands the OkHttp engine over
# itself), kotlinx.serialization's (the serializers of the routes, which the navigation saves across process death) and
# kotlinx.coroutines'. kube-kmp ships no rules and needs none: it creates no class by name and has no @Serializable class;
# its TLS and its keys are the platform's own providers, which R8 does not shrink. Checked on 23 December 2026 in
# app-android/build/outputs/mapping/minified/configuration.txt. A library that loads a class by name joins this file with
# a reason, and the minified check on an emulator (docs/RELEASING.md) is the proof.
