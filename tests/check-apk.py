"""Verify the signed universal package against the assets and prebuilt native runtime."""
import hashlib
import pathlib
import re
import struct
import zipfile

root = pathlib.Path(__file__).resolve().parent.parent
apk = root / "dist/JingyuCast-2.2.0-alpha2.apk"
with zipfile.ZipFile(apk) as bundle:
    assert bundle.testzip() is None
    for page in ("album", "remote", "diagnostics", "clip", "quick", "link", "report"):
        name = f"assets/{page}.html"
        assert bundle.read(name) == (root/"app/src/main"/name).read_bytes(), name
    for demo in ("JingyuCast-Sync.mp4", "JingyuCast-Sync.srt", "JingyuCast-Tracks.mp4"):
        name = "assets/demo/" + demo
        assert bundle.read(name) == (root/"docs"/demo).read_bytes() == (root/"app/src/main"/name).read_bytes(), demo
    print("7 browser pages and 3 local test files match the sources")
    dex = b''.join(bundle.read(f) for f in bundle.namelist() if f.endswith(".dex"))
    for cls in ("MainActivity", "service/AirPlayService", "bridge/NativeBridge", "photo/PhotoServer", "photo/PhotoAlbum", "ui/HarborKt", "renderer/PlaybackRecovery", "discovery/Publications", "discovery/LinkProbe", "renderer/MirrorHealth", "library/SmbLibrary", "library/MovieSource", "ui/LibraryScreenKt", "ui/LibraryMovieKt", "library/Subtitles", "library/MovieQueue", "library/MovieRemote", "ui/MovieControlsKt"):
        assert ("Lio/github/jqssun/airplay/" + cls + ";").encode() in dex
    assert b"Lcom/hierynomus/smbj/SMBClient;" in dex
    assert b"library/RemoteQueue;" in dex and b"ui/LibraryShelvesKt;" in dex
    for cls in ("renderer/BufferWatch", "service/CastDiagnostics", "service/CastReport", "service/TvResources", "ui/ReportScreenKt"):
        assert ("Lio/github/jqssun/airplay/" + cls + ";").encode() in dex
    assert b"CastDiagnosticsTest" not in dex
    for cls in ("renderer/TvPlaybackKt", "renderer/TvMemory", "service/ReceiverStartup",
                "ui/HarborLinkKt", "ui/TvImagesKt", "renderer/VideoPipeline"):
        assert ("Lio/github/jqssun/airplay/" + cls + ";").encode() in dex, cls
    for test in (b"IdleProfileTest", b"PlaybackProfileTest", b"ReceiverObserverTest", b"TvPerformanceTest", b"DisplayLoop;",
                 b"DacpControllerTest", b"TvDeviceTest", b"TvImageTest"):
        assert test not in dex, test
    for cls in ("renderer/MirrorClock", "renderer/MirrorQuality", "renderer/DrainTail", "service/MirrorAdjustment"):
        assert ("Lio/github/jqssun/airplay/" + cls + ";").encode() in dex
    assert b"library/MovieRecovery;" in dex and b"library/MovieHealth;" in dex
    assert b"audio/MusicSleepTimer;" in dex and b"ui/MusicScreenKt;" in dex
    assert b"service/CastControl;" in dex and b"ui/CastActionsKt;" in dex and b"discovery/LinkRecovery;" in dex
    assert b"clip/ClipServer;" in dex and b"clip/ClipFile;" in dex and b"clip/ClipCache;" in dex
    assert b"ui/ClipScreenKt;" in dex and b"ui/ClipPlaybackKt;" in dex
    assert b"ClipServerTest" not in dex
    for cls in ("service/LocalChecks", "renderer/FirstFrames", "library/RepeatRange", "ui/ViewingControls",
                "discovery/ShareDiscoveryKt", "discovery/OneTimeReport", "discovery/QuickGate",
                "network/VideoLink", "network/VideoSourceKt", "network/NetworkSession", "network/LinkReceiver",
                "network/RendererServer", "network/RendererDiscovery", "network/RendererEvents",
                "ui/QuickScreenKt", "ui/NetworkVideoKt", "ui/ShareReportKt", "ui/HealthCheckKt"):
        assert ("Lio/github/jqssun/airplay/" + cls + ";").encode() in dex, cls
    # Check the entry points for all ten 2.2 features in the actual APK.
    for cls in ("library/LoginVault", "ui/LoginOptionsKt", "library/FavoriteHistory",
                "ui/FavoriteAddressPickerKt", "ui/MovieSleepTimer", "ui/SkipOptionsKt",
                "library/MovieSearch", "library/PlaylistStore", "library/BookmarkStore",
                "library/MovieTime", "library/MacWake"):
        assert ("Lio/github/jqssun/airplay/" + cls + ";").encode() in dex, cls
    for test in (b"SavedLoginTvTest", b"FavoriteHistoryTvTest", b"MacWakeTest"):
        assert test not in dex, test
    assert b"Lokhttp3/OkHttpClient;" in dex
    assert b"Landroidx/media3/datasource/okhttp/OkHttpDataSource;" in dex
    for test in (b"LibraryLoopbackTest", b"HomeTvTest", b"LocalExperienceTest", b"RendererTest;",
                 b"HomeFeaturesTest", b"RendererHarness", b"ToolsHarness"):
        assert test not in dex, test
    assert not any(name.endswith(('.pem', '.jks', '.p12')) for name in bundle.namelist())
    bridge = (root/"app/src/main/kotlin/io/github/jqssun/airplay/bridge/NativeBridge.kt").read_text()
    methods = re.findall(r"external fun (\w+)\(", bridge)
    assert len(methods)>15
    abis = {"arm64-v8a": 183, "armeabi-v7a": 40, "x86_64": 62}
    receiver_libs = ("libairplay_native.so", "libcrypto.so", "liboboe.so", "libc++_shared.so")
    # AndroidX also ships one graphics path library per ABI through Gradle.
    all_libs = (*receiver_libs, "libandroidx.graphics.path.so")
    assert {f for f in bundle.namelist() if f.endswith(".so")} == {
        f"lib/{arch}/{lib}" for arch in abis for lib in all_libs
    }
    for arch, machine in abis.items():
        for lib in all_libs:
            data = bundle.read(f"lib/{arch}/{lib}")
            if lib in receiver_libs:
                assert data == (root/"app/src/main/jniLibs"/arch/lib).read_bytes()
            assert data.startswith(b'\x7fELF') and struct.unpack_from('<H',data,18)[0] == machine
        native = bundle.read(f"lib/{arch}/libairplay_native.so")
        for method in methods:
            assert method.encode() in dex, method
            symbol = f"Java_io_github_jqssun_airplay_bridge_NativeBridge_{method}"
            assert symbol.encode()+b'\0' in native, symbol
        print(arch, "library integrity and",len(methods),"JNI entry points OK")
assert (root/"dist/SHA256SUMS").read_text().startswith(hashlib.sha256(apk.read_bytes()).hexdigest())
print("APK verified",apk.stat().st_size,"bytes")
