# Shizuku starts the UserService by class name in a separate process.
-keep class dev.crossmacro.android.shizuku.ShellUserService { <init>(...); }
-keep class dev.crossmacro.android.shizuku.IShellService** { *; }
