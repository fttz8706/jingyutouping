"""A control point independent of the TV SOAP implementation. Loopback only."""
import asyncio
import subprocess
import sys
from datetime import timedelta

from async_upnp_client.aiohttp import AiohttpNotifyServer, AiohttpRequester
from async_upnp_client.client_factory import UpnpFactory
from async_upnp_client.profiles.dlna import DmrDevice


async def exercise(tv):
    def command(line):
        print(line, file=tv.stdin, flush=True)
        return tv.stdout.readline().strip()

    url = tv.stdout.readline().strip()
    assert url.startswith("http://127.0.0.1:") and url.endswith("/device.xml"), url
    requester = AiohttpRequester(timeout=20)
    device = await UpnpFactory(requester).async_create_device(url)
    assert DmrDevice.is_profile_device(device)
    assert "家庭 & 电视" in device.friendly_name
    player = DmrDevice(device, None)
    assert not player.has_next_transport_uri
    await player.async_update()
    assert player.transport_state.value == "NO_MEDIA_PRESENT"
    assert player.has_volume_level and player.has_volume_mute
    # Supply empty metadata to disable the client's automatic media URL probe.
    uri = "https://example.invalid/family.mp4?a=1&b=2"
    await player.async_set_transport_uri(uri, "家庭电影", meta_data="")
    await player.async_play()
    assert command("status") == "TRANSITIONING false"
    assert command("confirm") == "PLAYING true"
    await player.async_update()
    assert player.transport_state.value == "PLAYING"
    assert player.media_position == 1 and player.media_duration == 20
    assert player.current_track_uri == uri and player.av_transport_uri == uri
    await player.async_pause()
    assert command("status") == "PAUSED_PLAYBACK true"
    await player.async_seek_rel_time(timedelta(seconds=6))
    assert command("seek") == "PAUSED_PLAYBACK true"
    await player.async_set_volume_level(0.38)
    await player.async_mute_volume(True)
    await player.async_update()
    assert player.media_position == 6
    assert player.volume_level == 0.38 and player.is_volume_muted
    await player.async_play()
    assert command("status") == "PLAYING true"
    # Confirm that state changes make it through a real subscription, without polling.
    notify = AiohttpNotifyServer(requester, ("127.0.0.1", 0))
    await notify.async_start_server()
    observer = DmrDevice(device, notify.event_handler)
    received = asyncio.Event()

    def changed(service, variables):
        if observer.transport_state and observer.transport_state.value == "NO_MEDIA_PRESENT":
            received.set()

    try:
        observer.on_event = changed
        await observer.async_subscribe_services()
        assert observer.is_subscribed
        await player.async_stop()
        assert command("status") == "NO_MEDIA_PRESENT false"
        await asyncio.wait_for(received.wait(), timeout=15)
        await observer.async_unsubscribe_services()
        assert not observer.is_subscribed
    finally:
        await notify.async_stop_server()
    print("PASS async-upnp-client DMR XML, TV approval, URI, clock, pause, seek, volume, mute, resume, stop and events")


if __name__ == "__main__":
    with subprocess.Popen(
        ["java", "-Xmx96m", "-cp", sys.argv[1], "RendererHarness"],
        stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True
    ) as process:
        try:
            asyncio.run(exercise(process))
        finally:
            if process.poll() is None:
                print("quit", file=process.stdin, flush=True)
                try:
                    process.wait(timeout=12)
                except subprocess.TimeoutExpired:
                    process.kill()
        assert process.returncode == 0
