/*
 * The little that online rooms need from WebRTC, which lets two devices talk directly over the
 * internet. Android and Linux have different libraries for it (AndroidRtc.kt and PcRtc.kt); the
 * rooms themselves (Online.kt) are the same on both.
 */
package io.github.lionblaze55.holotrace.net

/** A server that helps two devices reach each other: STUN (finds their public address) or TURN (relays for them). */
class IceServer(val urls: List<String>, val user: String = "", val pass: String = "")

/** One way of reaching a device, passed to the other side as it's found. */
class Candidate(val sdp: String, val mid: String, val line: Int)

/** Makes connections. */
interface Rtc {
    /** Starts a connection that can use [servers]. Throws if WebRTC doesn't work here. */
    fun connect(servers: List<IceServer>, ev: RtcEvents): RtcPeer
}

/** What happens on a connection. Callbacks arrive on WebRTC's own threads. */
interface RtcEvents {
    /** A way to reach this device, to pass to the other side. */
    fun onCandidate(c: Candidate)
    /** The two sides can talk. */
    fun onOpen()
    /** The other side sent [text]. */
    fun onText(text: String)
    /** The connection failed or ended. May come more than once. */
    fun onClosed()
}

/** One side of a connection. The side that calls [offer] opens the channel both then talk over. */
interface RtcPeer {
    /** Opens a channel called [label] and describes this side; [done] gets the description to send across. */
    fun offer(label: String, done: (String) -> Unit)
    /** Answers the other side's [offer]; [done] gets the description to send back. */
    fun answer(offer: String, done: (String) -> Unit)
    /** Takes in the other side's [answer]. */
    fun accept(answer: String)
    /** Takes in a way to reach the other side. */
    fun add(c: Candidate)
    /** Sends [text]. Does nothing unless the channel is open. */
    fun send(text: String)
    fun close()
}
