package android.media;

public final class MediaCodecInfo {
    public String getName() { return "OMX.tv.decoder.avc"; }
    public CodecCapabilities getCapabilitiesForType(String mime) { return new CodecCapabilities(); }
    public static final class CodecCapabilities {
        public boolean isFeatureSupported(String feature) { return false; }
    }
}
