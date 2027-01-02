/*
 * How a room's phones talk, whatever carries the messages: room codes over the internet
 * (Online.kt) or the same Wi-Fi (Lan.kt). Messages are JSON objects (see core/.../net/Protocol.kt).
 *
 * Callbacks arrive on network threads. The session (session/Session.kt) moves what the UI needs
 * onto the main thread and hands in-match traffic straight to the game engine.
 */
package io.github.lionblaze55.holotrace.net

import kotlinx.serialization.json.JsonObject

/** The host's end of a room. */
interface HostTransport {
    /** "online" or "lan". */
    val kind: String
    /** Sends [o] to the rider with room id [id] ("p1", "p2", ...). Does nothing if they've left. */
    fun send(id: String, o: JsonObject)
    /**
     * Sends [o] to rider [id] the quickest way there is. It may never arrive, or arrive after later ones, so it's
     * only for snapshots, which make up for the ones before.
     */
    fun sendFast(id: String, o: JsonObject) = send(id, o)
    /** Sends [o] to every rider in the room. */
    fun broadcast(o: JsonObject)
    /** Disconnects rider [id]. Send them a "kick" message first so they know why. */
    fun kick(id: String)
    /** Updates what the room advertises (LAN discovery): its name and how many riders are in. */
    fun advertise(name: String, players: Int) {}
    /** Closes the room and disconnects everyone. */
    fun close()
}

/** What happens in a room, as the host sees it. */
interface HostEvents {
    /** The room is open; [address] is the room code or the LAN address to show. */
    fun onReady(address: String)
    /** A rider connected and was given room id [id]. Their "hello" message follows. */
    fun onJoin(id: String)
    /** Rider [id] sent [o]. */
    fun onMessage(id: String, o: JsonObject)
    /** Rider [id] disconnected (or was kicked). */
    fun onLeave(id: String)
    /** The room couldn't be opened or stopped working; [message] is shown to the player. */
    fun onError(message: String)
}

/** A rider's end of a room. */
interface ClientTransport {
    /** Sends [o] to the host. Does nothing before the connection opens or after it closes. */
    fun send(o: JsonObject)
    /** Sends [o] the quickest way there is, for controls: like [HostTransport.sendFast], it may not arrive. */
    fun sendFast(o: JsonObject) = send(o)
    /** Leaves the room. */
    fun close()
}

/** What happens in a room, as a rider who joined sees it. */
interface ClientEvents {
    /** Connected to the host. The rider sends "hello" now. */
    fun onOpen()
    /** The host sent [o]. */
    fun onMessage(o: JsonObject)
    /** The connection ended or never opened; [reason] is shown to the player. */
    fun onClose(reason: String)
}

/** Room codes: five characters that are easy to read out (no 0/O or 1/I). */
object RoomCode {
    /** The characters a code may use. */
    const val CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    /** A new random code of [n] characters. */
    fun make(n: Int = 5): String = (1..n).map { CHARS.random() }.joinToString("")
    /** A typed code tidied up: upper case, only valid characters. */
    fun clean(s: String): String = s.uppercase().filter { it in CHARS }.take(8)
}
