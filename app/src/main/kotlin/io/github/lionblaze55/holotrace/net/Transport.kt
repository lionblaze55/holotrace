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
    fun send(id: String, o: JsonObject)
    fun broadcast(o: JsonObject)
    fun kick(id: String)
    /** Updates what the room advertises (LAN discovery): its name and how many riders are in. */
    fun advertise(name: String, players: Int) {}
    fun close()
}

/** What happens in a room, as the host sees it. */
interface HostEvents {
    /** The room is open; [address] is the room code or the LAN address to show. */
    fun onReady(address: String)
    fun onJoin(id: String)
    fun onMessage(id: String, o: JsonObject)
    fun onLeave(id: String)
    fun onError(message: String)
}

/** A rider's end of a room. */
interface ClientTransport {
    fun send(o: JsonObject)
    fun close()
}

/** What happens in a room, as a rider who joined sees it. */
interface ClientEvents {
    fun onOpen()
    fun onMessage(o: JsonObject)
    fun onClose(reason: String)
}

/** Room codes: five characters that are easy to read out (no 0/O or 1/I). */
object RoomCode {
    const val CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    fun make(n: Int = 5): String = (1..n).map { CHARS.random() }.joinToString("")
    /** A typed code tidied up: upper case, only valid characters. */
    fun clean(s: String): String = s.uppercase().filter { it in CHARS }.take(8)
}
