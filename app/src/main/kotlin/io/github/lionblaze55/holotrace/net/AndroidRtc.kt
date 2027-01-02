/*
 * WebRTC on Android, through Stream's build of Google's library. See Rtc.kt.
 */
package io.github.lionblaze55.holotrace.net

import android.content.Context
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.nio.ByteBuffer

class AndroidRtc(private val ctx: Context) : Rtc {
    /** WebRTC's factory, made the first time it's needed. */
    private val factory by lazy {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(ctx.applicationContext).createInitializationOptions())
        PeerConnectionFactory.builder().createPeerConnectionFactory()
    }

    override fun connect(servers: List<IceServer>, ev: RtcEvents): RtcPeer = Peer(servers, ev)

    private inner class Peer(servers: List<IceServer>, private val ev: RtcEvents) : RtcPeer, PeerConnection.Observer {
        @Volatile private var channel: DataChannel? = null
        @Volatile private var fast: DataChannel? = null
        private val pc = checkNotNull(factory.createPeerConnection(PeerConnection.RTCConfiguration(servers.map {
            PeerConnection.IceServer.builder(it.urls).setUsername(it.user).setPassword(it.pass).createIceServer()
        }), this)) { "WebRTC wouldn't start a connection" }

        override fun offer(label: String, done: (String) -> Unit) {
            open(pc.createDataChannel(label, DataChannel.Init().apply { ordered = true }))
            open(pc.createDataChannel(RtcPeer.FAST, DataChannel.Init().apply { ordered = false; maxRetransmits = 0 }))
            pc.createOffer(Sdp { pc.setLocalDescription(Sdp(), it); done(it.description) }, MediaConstraints())
        }
        override fun answer(offer: String, done: (String) -> Unit) {
            pc.setRemoteDescription(Sdp(), SessionDescription(SessionDescription.Type.OFFER, offer))
            pc.createAnswer(Sdp { pc.setLocalDescription(Sdp(), it); done(it.description) }, MediaConstraints())
        }
        override fun accept(answer: String) = pc.setRemoteDescription(Sdp(), SessionDescription(SessionDescription.Type.ANSWER, answer))
        override fun add(c: Candidate) { pc.addIceCandidate(IceCandidate(c.mid, c.line, c.sdp)) }
        override fun send(text: String) {
            val d = channel ?: return
            if (d.state() == DataChannel.State.OPEN) d.send(DataChannel.Buffer(ByteBuffer.wrap(text.toByteArray()), false))
        }
        override fun sendFast(data: ByteArray): Boolean {
            val d = fast?.takeIf { it.state() == DataChannel.State.OPEN } ?: return false
            if (d.bufferedAmount() < RtcPeer.BACKED_UP) d.send(DataChannel.Buffer(ByteBuffer.wrap(data), true))
            return true
        }
        override fun close() { runCatching { channel?.close(); fast?.close(); pc.close() } }

        /** Watches [d], one of the two channels. The connection counts as open once the first one is. */
        private fun open(d: DataChannel) {
            val main = d.label() != RtcPeer.FAST
            if (main) channel = d else fast = d
            d.registerObserver(object : DataChannel.Observer {
                override fun onBufferedAmountChange(previous: Long) {}
                override fun onStateChange() { if (main) when (d.state()) { DataChannel.State.OPEN -> ev.onOpen(); DataChannel.State.CLOSED -> ev.onClosed(); else -> {} } }
                override fun onMessage(b: DataChannel.Buffer) { val bytes = ByteArray(b.data.remaining()); b.data.get(bytes); if (b.binary) ev.onData(bytes) else ev.onText(String(bytes)) }
            })
            if (main && d.state() == DataChannel.State.OPEN) ev.onOpen()   // it can open before it's handed over
        }

        override fun onIceCandidate(c: IceCandidate) = ev.onCandidate(Candidate(c.sdp, c.sdpMid ?: "0", c.sdpMLineIndex))
        override fun onDataChannel(d: DataChannel) = open(d)
        override fun onIceConnectionChange(s: PeerConnection.IceConnectionState?) {
            if (s == PeerConnection.IceConnectionState.FAILED || s == PeerConnection.IceConnectionState.CLOSED) ev.onClosed()
        }
        override fun onSignalingChange(s: PeerConnection.SignalingState?) {}
        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) {}
        override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) {}
        override fun onAddStream(s: MediaStream?) {}
        override fun onRemoveStream(s: MediaStream?) {}
        override fun onRenegotiationNeeded() {}
    }

    /** Calls [ok] with an offer or answer once it's made. Failures show up as a connection that never opens. */
    private class Sdp(private val ok: (SessionDescription) -> Unit = {}) : SdpObserver {
        override fun onCreateSuccess(d: SessionDescription) = ok(d)
        override fun onSetSuccess() {}
        override fun onCreateFailure(e: String?) {}
        override fun onSetFailure(e: String?) {}
    }
}
