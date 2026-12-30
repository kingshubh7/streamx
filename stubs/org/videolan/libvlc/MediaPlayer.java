package org.videolan.libvlc;

import android.net.Uri;
import org.videolan.libvlc.interfaces.AbstractVLCEvent;
import org.videolan.libvlc.interfaces.ILibVLC;
import org.videolan.libvlc.interfaces.IMedia;
import org.videolan.libvlc.util.DisplayManager;
import org.videolan.libvlc.util.VLCVideoLayout;

public class MediaPlayer {
    public enum ScaleType {
        SURFACE_BEST_FIT,
        SURFACE_FIT_SCREEN,
        SURFACE_FILL,
        SURFACE_16_9,
        SURFACE_4_3,
        SURFACE_ORIGINAL
    }

    public static class TrackDescription {
        public int id;
        public String name;
    }

    public static class Event extends AbstractVLCEvent {
        public static final int Opening = 258;
        public static final int Buffering = 259;
        public static final int Playing = 260;
        public static final int Paused = 261;
        public static final int EndReached = 265;
        public static final int EncounteredError = 266;
        public static final int TimeChanged = 267;
        public static final int LengthChanged = 273;
        public static final int Vout = 274;

        protected Event(int type) {
            super(type);
        }

        public float getBuffering() {
            throw new RuntimeException("Stub");
        }

        public long getLengthChanged() {
            throw new RuntimeException("Stub");
        }

        public long getTimeChanged() {
            throw new RuntimeException("Stub");
        }
    }

    public interface EventListener extends AbstractVLCEvent.Listener<Event> {
    }

    public MediaPlayer(ILibVLC libVlc) {
        throw new RuntimeException("Stub");
    }

    public void setUseOrientationFromBounds(Boolean enabled) {
        throw new RuntimeException("Stub");
    }

    public void attachViews(VLCVideoLayout layout, DisplayManager dm, boolean subtitles, boolean textureView) {
        throw new RuntimeException("Stub");
    }

    public void detachViews() {
        throw new RuntimeException("Stub");
    }

    public void setVideoScale(ScaleType type) {
        throw new RuntimeException("Stub");
    }

    public void setScale(float scale) {
        throw new RuntimeException("Stub");
    }

    public void setAspectRatio(String aspectRatio) {
        throw new RuntimeException("Stub");
    }

    public void setEventListener(EventListener listener) {
        throw new RuntimeException("Stub");
    }

    public void setMedia(IMedia media) {
        throw new RuntimeException("Stub");
    }

    public void play() {
        throw new RuntimeException("Stub");
    }

    public void pause() {
        throw new RuntimeException("Stub");
    }

    public void stop() {
        throw new RuntimeException("Stub");
    }

    public boolean isPlaying() {
        throw new RuntimeException("Stub");
    }

    public long getLength() {
        throw new RuntimeException("Stub");
    }

    public long getTime() {
        throw new RuntimeException("Stub");
    }

    public long setTime(long time, boolean fast) {
        throw new RuntimeException("Stub");
    }

    public void setRate(float rate) {
        throw new RuntimeException("Stub");
    }

    public int setVolume(int volume) {
        throw new RuntimeException("Stub");
    }

    public TrackDescription[] getAudioTracks() {
        throw new RuntimeException("Stub");
    }

    public int getAudioTrack() {
        throw new RuntimeException("Stub");
    }

    public boolean setAudioTrack(int id) {
        throw new RuntimeException("Stub");
    }

    public long getAudioDelay() {
        throw new RuntimeException("Stub");
    }

    public boolean setAudioDelay(long delay) {
        throw new RuntimeException("Stub");
    }

    public TrackDescription[] getSpuTracks() {
        throw new RuntimeException("Stub");
    }

    public int getSpuTrack() {
        throw new RuntimeException("Stub");
    }

    public boolean setSpuTrack(int id) {
        throw new RuntimeException("Stub");
    }

    public long getSpuDelay() {
        throw new RuntimeException("Stub");
    }

    public boolean setSpuDelay(long delay) {
        throw new RuntimeException("Stub");
    }

    public boolean addSlave(int type, Uri uri, boolean select) {
        throw new RuntimeException("Stub");
    }

    public IMedia.VideoTrack getCurrentVideoTrack() {
        throw new RuntimeException("Stub");
    }

    public int setRenderer(RendererItem item) {
        throw new RuntimeException("Stub");
    }

    public void updateVideoSurfaces() {
        throw new RuntimeException("Stub");
    }

    public void release() {
        throw new RuntimeException("Stub");
    }
}
