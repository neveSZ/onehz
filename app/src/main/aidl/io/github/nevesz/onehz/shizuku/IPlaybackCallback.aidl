package io.github.nevesz.onehz.shizuku;

/** Media playback changes reported by the privileged service. */
oneway interface IPlaybackCallback {
    void onPlaybackSignal(int uid, int usage, int contentType, boolean active);
}
