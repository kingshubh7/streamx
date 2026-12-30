package org.videolan.libvlc.interfaces;

public abstract class AbstractVLCEvent {
    public final int type;

    protected AbstractVLCEvent(int type) {
        this.type = type;
    }

    public interface Listener<T extends AbstractVLCEvent> {
        void onEvent(T event);
    }
}
