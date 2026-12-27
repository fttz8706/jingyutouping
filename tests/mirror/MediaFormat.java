package android.media;

/** The simulated legacy decoder accepts MIME and dimensions, but no optional format keys. */
public final class MediaFormat {
    int options;
    public static MediaFormat createVideoFormat(String mime, int width, int height) {
        if (!"video/avc".equals(mime) || width != 1280 || height != 720)
            throw new AssertionError("fallback changed the stream type or size");
        return new MediaFormat();
    }
    public void setInteger(String key, int value) { options++; }
}
