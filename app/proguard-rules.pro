# WorkerManager instantiates this app's workers by class name.
-keep class com.saif.downloader.** extends androidx.work.ListenableWorker { public <init>(...); }
-keep class com.arthenica.ffmpegkit.** { *; }
