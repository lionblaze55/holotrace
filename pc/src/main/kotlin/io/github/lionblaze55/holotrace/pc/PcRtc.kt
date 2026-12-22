/*
 * WebRTC on Linux, through webrtc-java. See shared/.../net/Rtc.kt.
 */
package io.github.lionblaze55.holotrace.pc

import dev.onvoid.webrtc.CreateSessionDescriptionObserver
import dev.onvoid.webrtc.PeerConnectionFactory
import dev.onvoid.webrtc.PeerConnectionObserver
import dev.onvoid.webrtc.RTCAnswerOptions
import dev.onvoid.webrtc.RTCConfiguration
import dev.onvoid.webrtc.RTCDataChannel
import dev.onvoid.webrtc.RTCDataChannelBuffer
import dev.onvoid.webrtc.RTCDataChannelInit
import dev.onvoid.webrtc.RTCDataChannelObserver
import dev.onvoid.webrtc.RTCDataChannelState
import dev.onvoid.webrtc.RTCIceCandidate
import dev.onvoid.webrtc.RTCIceConnectionState
import dev.onvoid.webrtc.RTCIceServer
import dev.onvoid.webrtc.RTCOfferOptions
import dev.onvoid.webrtc.RTCSdpType
import dev.onvoid.webrtc.RTCSessionDescription
import dev.onvoid.webrtc.SetSessionDescriptionObserver
import dev.onvoid.webrtc.media.audio.AudioDeviceModule
import dev.onvoid.webrtc.media.audio.AudioLayer
import io.github.lionblaze55.holotrace.net.Candidate
import io.github.lionblaze55.holotrace.net.IceServer
import io.github.lionblaze55.holotrace.net.Rtc
import io.github.lionblaze55.holotrace.net.RtcEvents
import io.github.lionblaze55.holotrace.net.RtcPeer
import java.nio.ByteBuffer

object PcRtc : Rtc {
    /** WebRTC's factory, made the first time it's needed. It's told to leave the sound card alone. */
    private val factory by lazy { PeerConnectionFactory(AudioDeviceModule(AudioLayer.kDummyAudio)) }

    override fun connect(servers: List<IceServer>, ev: RtcEvents): RtcPeer = Peer(servers, ev)

    private class Peer(servers: List<IceServer>, private val ev: RtcEvents) : RtcPeer, PeerConnectionObserver {
        @Volatile private var channel: RTCDataChannel? = null
        private val pc = factory.createPeerConnection(RTCConfiguration().apply {
            iceServers = servers.map { s -> RTCIceServer().apply { urls = s.urls; username = s.user; password = s.pass } }
        }, this)

        override fun offer(label: String, done: (String) -> Unit) {
            open(pc.createDataChannel(label, RTCDataChannelInit().apply { ordered = true }))
            pc.createOffer(RTCOfferOptions(), Made { pc.setLocalDescription(it, Taken); done(it.sdp) })
        }
        override fun answer(offer: String, done: (String) -> Unit) {
            pc.setRemoteDescription(RTCSessionDescription(RTCSdpType.OFFER, offer), Taken)
            pc.createAnswer(RTCAnswerOptions(), Made { pc.setLocalDescription(it, Taken); done(it.sdp) })
        }
        override fun accept(answer: String) = pc.setRemoteDescription(RTCSessionDescription(RTCSdpType.ANSWER, answer), Taken)
        override fun add(c: Candidate) = pc.addIceCandidate(RTCIceCandidate(c.mid, c.line, c.sdp))
        override fun send(text: String) {
            val d = channel ?: return
            if (d.state == RTCDataChannelState.OPEN) d.send(RTCDataChannelBuffer(ByteBuffer.wrap(text.toByteArray()), false))
        }
        override fun close() { runCatching { channel?.close(); pc.close() } }

        /** Watches [d], the channel the two sides talk over. */
        private fun open(d: RTCDataChannel) {
            channel = d
            d.registerObserver(object : RTCDataChannelObserver {
                override fun onBufferedAmountChange(previous: Long) {}
                override fun onStateChange() { when (d.state) { RTCDataChannelState.OPEN -> ev.onOpen(); RTCDataChannelState.CLOSED -> ev.onClosed(); else -> {} } }
                override fun onMessage(b: RTCDataChannelBuffer) { val bytes = ByteArray(b.data.remaining()); b.data.get(bytes); ev.onText(String(bytes)) }
            })
            if (d.state == RTCDataChannelState.OPEN) ev.onOpen()   // it can open before it's handed over
        }

        override fun onIceCandidate(c: RTCIceCandidate) = ev.onCandidate(Candidate(c.sdp, c.sdpMid ?: "0", c.sdpMLineIndex))
        override fun onDataChannel(d: RTCDataChannel) = open(d)
        override fun onIceConnectionChange(s: RTCIceConnectionState) {
            if (s == RTCIceConnectionState.FAILED || s == RTCIceConnectionState.CLOSED) ev.onClosed()
        }
    }

    /** Calls [ok] with an offer or answer once it's made. Failures show up as a connection that never opens. */
    private class Made(private val ok: (RTCSessionDescription) -> Unit) : CreateSessionDescriptionObserver {
        override fun onSuccess(d: RTCSessionDescription) = ok(d)
        override fun onFailure(e: String?) {}
    }
    private object Taken : SetSessionDescriptionObserver {
        override fun onSuccess() {}
        override fun onFailure(e: String?) {}
    }
}
