# Shizuku 的 newProcess 在 13.x 是私有方法，通过反射调用
-keep class rikka.shizuku.Shizuku { *; }
-keep class rikka.shizuku.ShizukuRemoteProcess { *; }
-keep class moe.shizuku.** { *; }
