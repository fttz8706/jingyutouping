// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.network

internal const val RENDERER_URN = "urn:schemas-upnp-org:device:MediaRenderer:1"
internal const val PROTOCOLS = "http-get:*:video/mp4:*,http-get:*:video/quicktime:*,http-get:*:video/x-m4v:*"
internal const val XML_DECL = "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
internal fun xml(value: String) = value.replace("&", "&amp;").replace("<", "&lt;")
    .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")

private const val INSTANCE = "InstanceID:!InstanceID"
private const val CHANNEL = "$INSTANCE Channel:!Channel"

internal class RendererAction(val name: String, val input: String = "", val output: String = "") {
    fun args(inputSide: Boolean) = (if (inputSide) input else output).split(' ').filter { it.isNotBlank() }
        .associate { it.substringBefore(':') to it.substringAfter(':').replace("!", "A_ARG_TYPE_") }
}

internal enum class RendererService(val label: String, val actions: List<RendererAction>) {
    TRANSPORT("AVTransport", listOf(
        RendererAction("SetAVTransportURI", "$INSTANCE CurrentURI:AVTransportURI CurrentURIMetaData:AVTransportURIMetaData"),
        RendererAction("Play", "$INSTANCE Speed:TransportPlaySpeed"),
        RendererAction("Pause", INSTANCE),
        RendererAction("Stop", INSTANCE),
        RendererAction("Seek", "$INSTANCE Unit:!SeekMode Target:!SeekTarget"),
        RendererAction("GetTransportInfo", INSTANCE, "CurrentTransportState:TransportState CurrentTransportStatus:TransportStatus CurrentSpeed:TransportPlaySpeed"),
        RendererAction("GetPositionInfo", INSTANCE, "Track:CurrentTrack TrackDuration:CurrentTrackDuration TrackMetaData:CurrentTrackMetaData TrackURI:CurrentTrackURI RelTime:RelativeTimePosition AbsTime:AbsoluteTimePosition RelCount:RelativeCounterPosition AbsCount:AbsoluteCounterPosition"),
        RendererAction("GetMediaInfo", INSTANCE, "NrTracks:NumberOfTracks MediaDuration:CurrentMediaDuration CurrentURI:AVTransportURI CurrentURIMetaData:AVTransportURIMetaData NextURI:NextAVTransportURI NextURIMetaData:NextAVTransportURIMetaData PlayMedium:PlaybackStorageMedium RecordMedium:RecordStorageMedium WriteStatus:RecordMediumWriteStatus"),
        RendererAction("GetTransportSettings", INSTANCE, "PlayMode:CurrentPlayMode RecQualityMode:CurrentRecordQualityMode"),
        RendererAction("GetDeviceCapabilities", INSTANCE, "PlayMedia:PossiblePlaybackStorageMedia RecMedia:PossibleRecordStorageMedia RecQualityModes:PossibleRecordQualityModes"),
        RendererAction("GetCurrentTransportActions", INSTANCE, "Actions:CurrentTransportActions")
    )),
    RENDERING("RenderingControl", listOf(
        RendererAction("ListPresets", INSTANCE, "CurrentPresetNameList:PresetNameList"),
        RendererAction("SelectPreset", "$INSTANCE PresetName:!PresetName"),
        RendererAction("GetVolume", CHANNEL, "CurrentVolume:Volume"),
        RendererAction("SetVolume", "$CHANNEL DesiredVolume:Volume"),
        RendererAction("GetMute", CHANNEL, "CurrentMute:Mute"),
        RendererAction("SetMute", "$CHANNEL DesiredMute:Mute")
    )),
    CONNECTION("ConnectionManager", listOf(
        RendererAction("GetProtocolInfo", output = "Source:SourceProtocolInfo Sink:SinkProtocolInfo"),
        RendererAction("GetCurrentConnectionIDs", output = "ConnectionIDs:CurrentConnectionIDs"),
        RendererAction("GetCurrentConnectionInfo", "ConnectionID:!ConnectionID", "RcsID:!RcsID AVTransportID:!AVTransportID ProtocolInfo:!ProtocolInfo PeerConnectionManager:!ConnectionManager PeerConnectionID:!ConnectionID Direction:!Direction Status:!ConnectionStatus")
    ));

    val urn get() = "urn:schemas-upnp-org:service:$label:1"
    val description by lazy { buildDescription() }

    private fun buildDescription(): String = buildString {
        append(XML_DECL)
        append("""<scpd xmlns="urn:schemas-upnp-org:service-1-0"><specVersion><major>1</major><minor>0</minor></specVersion><actionList>""")
        val variables = linkedSetOf<String>()
        for (action in actions) {
            append("<action><name>${action.name}</name><argumentList>")
            for (input in listOf(true, false)) for ((arg, variable) in action.args(input)) {
                variables += variable
                val dir = if (input) "in" else "out"
                append("<argument><name>$arg</name><direction>$dir</direction>")
                append("<relatedStateVariable>$variable</relatedStateVariable></argument>")
            }
            append("</argumentList></action>")
        }
        append("</actionList><serviceStateTable>")
        if (this@RendererService != CONNECTION) variables += "LastChange"
        for (variable in variables) {
            val type = when (variable) {
                "Volume" -> "ui2"
                "Mute" -> "boolean"
                "A_ARG_TYPE_InstanceID", "CurrentTrack", "NumberOfTracks" -> "ui4"
                "A_ARG_TYPE_ConnectionID", "A_ARG_TYPE_RcsID", "A_ARG_TYPE_AVTransportID",
                "AbsoluteCounterPosition", "RelativeCounterPosition" -> "i4"
                "AVTransportURI", "NextAVTransportURI", "CurrentTrackURI" -> "uri"
                else -> "string"
            }
            val evented = variable in setOf("LastChange", "CurrentConnectionIDs", "SourceProtocolInfo", "SinkProtocolInfo")
            append("""<stateVariable sendEvents="${if (evented) "yes" else "no"}"><name>$variable</name><dataType>$type</dataType>""")
            val allowed = when (variable) {
                "A_ARG_TYPE_SeekMode" -> listOf("REL_TIME", "ABS_TIME")
                "A_ARG_TYPE_Channel" -> listOf("Master")
                "TransportPlaySpeed" -> listOf("1")
                "TransportState" -> listOf("STOPPED","PAUSED_PLAYBACK","PLAYING","TRANSITIONING","NO_MEDIA_PRESENT")
                "TransportStatus" -> listOf("OK","ERROR_OCCURRED")
                "CurrentPlayMode" -> listOf("NORMAL")
                "PlaybackStorageMedium" -> listOf("NETWORK", "NONE")
                "A_ARG_TYPE_PresetName" -> listOf("FactoryDefaults")
                "A_ARG_TYPE_Direction" -> listOf("Input","Output")
                "A_ARG_TYPE_ConnectionStatus" -> listOf("OK","Unknown","ContentFormatMismatch","InsufficientBandwidth","UnreliableChannel")
                else -> emptyList()
            }
            if (allowed.isNotEmpty()) {
                append("<allowedValueList>")
                allowed.forEach { append("<allowedValue>$it</allowedValue>") }
                append("</allowedValueList>")
            }
            if (variable == "Volume") append("<allowedValueRange><minimum>0</minimum><maximum>100</maximum><step>1</step></allowedValueRange>")
            append("</stateVariable>")
        }
        append("</serviceStateTable></scpd>")
    }
}

internal fun deviceDescription(name: String, uuid: String, eventBase: String) = buildString {
    append(XML_DECL)
    append("""<root xmlns="urn:schemas-upnp-org:device-1-0" xmlns:dlna="urn:schemas-dlna-org:device-1-0">""")
    append("<specVersion><major>1</major><minor>0</minor></specVersion><device>")
    append("<deviceType>$RENDERER_URN</deviceType><friendlyName>${xml(name)} · DLNA</friendlyName>")
    append("<manufacturer>Jingyu Cast</manufacturer><modelName>Jingyu Cast TV</modelName><modelNumber>2.2</modelNumber>")
    append("<UDN>$uuid</UDN><dlna:X_DLNADOC>DMR-1.50</dlna:X_DLNADOC><serviceList>")
    for (service in RendererService.entries) {
        val id = service.label
        append("<service><serviceType>${service.urn}</serviceType><serviceId>urn:upnp-org:serviceId:$id</serviceId>")
        append("<SCPDURL>/$id.xml</SCPDURL><controlURL>/control/$id</controlURL>")
        append("<eventSubURL>$eventBase/event/$id</eventSubURL></service>")
    }
    append("</serviceList></device></root>")
}
