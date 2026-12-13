# kotlinx-coroutines-android 靠 ServiceLoader 注册 Main 调度器，
# R8 会改名/删掉 META-INF/services 指向的类，导致启动即崩
# （Module with the Main dispatcher is missing，0.4.03 真机实测）。
-keep class kotlinx.coroutines.android.AndroidDispatcherFactory { *; }
-keep class kotlinx.coroutines.android.AndroidExceptionPreHandler { *; }
-keep class * implements kotlinx.coroutines.internal.MainDispatcherFactory { *; }
-keep class * implements kotlinx.coroutines.CoroutineExceptionHandler { *; }
