package dev.lensflow.app;
import dev.lensflow.app.IAceEvents;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
interface IAceRadio {
    oneway void start(long handle, String expected, IAceEvents events);
    oneway void selectCamera(int index);
    boolean current();
    Bundle page(int offset, int limit);
    byte[] mediaChunk(String path, long position, int count);
    byte[] thumbnail(String path);
    long[] metadata(String path);
    ParcelFileDescriptor localVideo(String path,long limit);
    ParcelFileDescriptor stream(String path);
    int streamResult();
    int fileIssue();
    oneway void cancel();
}
