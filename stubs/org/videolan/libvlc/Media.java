package org.videolan.libvlc;

import android.net.Uri;
import java.io.FileDescriptor;
import org.videolan.libvlc.interfaces.ILibVLC;
import org.videolan.libvlc.interfaces.IMedia;

public class Media implements IMedia {
    public Media(ILibVLC libVlc, Uri uri) {
        throw new RuntimeException("Stub");
    }

    public Media(ILibVLC libVlc, FileDescriptor fd) {
        throw new RuntimeException("Stub");
    }

    public void setHWDecoderEnabled(boolean enabled, boolean force) {
        throw new RuntimeException("Stub");
    }

    public void addOption(String option) {
        throw new RuntimeException("Stub");
    }

    public void release() {
        throw new RuntimeException("Stub");
    }
}
