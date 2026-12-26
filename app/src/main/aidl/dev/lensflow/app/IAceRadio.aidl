package dev.lensflow.app;
import dev.lensflow.app.IAceEvents;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
interface IAceRadio {
    oneway void start(long handle, String expected, IAceEvents events);
    oneway void selectCamera(int index);
    boolean current();
    Bundle page(int offset, int limit);
    long[] metadata(String path);
    oneway void stream(String path, in ParcelFileDescriptor sink);
    oneway void cancel();
}
