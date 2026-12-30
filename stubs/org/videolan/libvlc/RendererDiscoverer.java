package org.videolan.libvlc;

import org.videolan.libvlc.interfaces.ILibVLC;

public class RendererDiscoverer {
    public static class Description {
        public String name;
    }

    public static class Event {
        public int type;
        public static final int ItemAdded = 1282;
        public static final int ItemDeleted = 1283;

        public RendererItem getItem() {
            throw new RuntimeException("Stub");
        }
    }

    public interface EventListener {
        void onEvent(Event event);
    }

    public RendererDiscoverer(ILibVLC libVlc, String name) {
        throw new RuntimeException("Stub");
    }

    public static Description[] list(ILibVLC libVlc) {
        throw new RuntimeException("Stub");
    }

    public void setEventListener(EventListener listener) {
        throw new RuntimeException("Stub");
    }

    public boolean start() {
        throw new RuntimeException("Stub");
    }

    public void stop() {
        throw new RuntimeException("Stub");
    }

    public void release() {
        throw new RuntimeException("Stub");
    }
}
