# ONNX Runtime's native bindings resolve its Java classes and members by name.
-keep class ai.onnxruntime.** { *; }

# WorkManager persists these names in existing schedules and reflects the constructors.
-keep class com.lumio.gallery.data.IndexWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class com.lumio.gallery.data.TrashWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class com.lumio.gallery.widget.PhotoWidgetWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
