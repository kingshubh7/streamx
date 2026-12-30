package org.videolan.libvlc.interfaces;

public interface IMedia {
    class VideoTrack {
        public int height;
        public int width;
        public int sarNum;
        public int sarDen;
    }

    class Slave {
        public static class Type {
            public static final int Subtitle = 0;
            public static final int Audio = 1;
        }
    }
}
