# Shizuku 会在独立进程里用反射实例化这个类，名字不能被混淆
-keep class com.keepdata.app.ShellService { *; }
-keepclassmembers class com.keepdata.app.ShellService {
    public <init>();
    public <init>(android.content.Context);
}
