/*
 * 4x4 matrices for transforms and cameras, stored column-major in a FloatArray(16) exactly as
 * OpenGL expects them (element [col * 4 + row]).
 */
package io.github.lionblaze55.holotrace.core.gfx

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Matrix helpers. Functions write into their first argument and return it, so no garbage is made per frame. */
object Mat4 {
    /** A new identity matrix. */
    fun identity(): FloatArray = FloatArray(16).also { setIdentity(it) }

    /** Sets [m] to the identity. */
    fun setIdentity(m: FloatArray): FloatArray { m.fill(0f); m[0] = 1f; m[5] = 1f; m[10] = 1f; m[15] = 1f; return m }

    /** out = a * b. [out] may not be [a] or [b]. */
    fun mul(out: FloatArray, a: FloatArray, b: FloatArray): FloatArray {
        for (c in 0 until 4) for (r in 0 until 4) {
            out[c * 4 + r] = a[r] * b[c * 4] + a[4 + r] * b[c * 4 + 1] + a[8 + r] * b[c * 4 + 2] + a[12 + r] * b[c * 4 + 3]
        }
        return out
    }

    /**
     * Sets [m] to translate(p) * rotate(euler XYZ r) * scale(s): the same as three.js
     * Matrix4.compose with an XYZ Euler, which the model code was written against.
     */
    fun compose(m: FloatArray, px: Float, py: Float, pz: Float, rx: Float, ry: Float, rz: Float, sx: Float, sy: Float, sz: Float): FloatArray {
        val a = cos(rx); val b = sin(rx); val c = cos(ry); val d = sin(ry); val e = cos(rz); val f = sin(rz)
        val ae = a * e; val af = a * f; val be = b * e; val bf = b * f
        // rotation part for XYZ order (columns)
        m[0] = c * e * sx; m[1] = (af + be * d) * sx; m[2] = (bf - ae * d) * sx; m[3] = 0f
        m[4] = -c * f * sy; m[5] = (ae - bf * d) * sy; m[6] = (be + af * d) * sy; m[7] = 0f
        m[8] = d * sz; m[9] = -b * c * sz; m[10] = a * c * sz; m[11] = 0f
        m[12] = px; m[13] = py; m[14] = pz; m[15] = 1f
        return m
    }

    /** A perspective projection: vertical field of view [fovDeg], [aspect] = width / height. */
    fun perspective(m: FloatArray, fovDeg: Float, aspect: Float, near: Float, far: Float): FloatArray {
        val f = 1f / tan(Math.toRadians(fovDeg.toDouble() / 2).toFloat())
        m.fill(0f)
        m[0] = f / aspect; m[5] = f
        m[10] = (far + near) / (near - far); m[11] = -1f
        m[14] = 2 * far * near / (near - far)
        return m
    }

    /** An orthographic projection onto the pixel rectangle 0..w, 0..h (y down), for the HUD. */
    fun ortho2d(m: FloatArray, w: Float, h: Float): FloatArray {
        m.fill(0f)
        m[0] = 2f / w; m[5] = -2f / h; m[10] = -1f
        m[12] = -1f; m[13] = 1f; m[15] = 1f
        return m
    }

    /** A view matrix for a camera at (ex, ey, ez) looking at (tx, ty, tz) with world up +y, rolled by [roll] radians. */
    fun lookAt(m: FloatArray, ex: Float, ey: Float, ez: Float, tx: Float, ty: Float, tz: Float, roll: Float = 0f): FloatArray {
        // forward
        var fx = tx - ex; var fy = ty - ey; var fz = tz - ez
        var l = sqrt(fx * fx + fy * fy + fz * fz); fx /= l; fy /= l; fz /= l
        // right = forward x up
        var rx = -fz; var ry = 0f; var rz = fx
        l = sqrt(rx * rx + rz * rz); if (l < 1e-6f) { rx = 1f; rz = 0f; l = 1f }
        rx /= l; rz /= l
        // up = right x forward
        var ux = ry * fz - rz * fy; var uy = rz * fx - rx * fz; var uz = rx * fy - ry * fx
        if (roll != 0f) {
            val c = cos(roll); val s = sin(roll)
            val nrx = rx * c + ux * s; val nry = ry * c + uy * s; val nrz = rz * c + uz * s
            ux = ux * c - rx * s; uy = uy * c - ry * s; uz = uz * c - rz * s
            rx = nrx; ry = nry; rz = nrz
        }
        m[0] = rx; m[4] = ry; m[8] = rz
        m[1] = ux; m[5] = uy; m[9] = uz
        m[2] = -fx; m[6] = -fy; m[10] = -fz
        m[3] = 0f; m[7] = 0f; m[11] = 0f
        m[12] = -(rx * ex + ry * ey + rz * ez)
        m[13] = -(ux * ex + uy * ey + uz * ez)
        m[14] = fx * ex + fy * ey + fz * ez
        m[15] = 1f
        return m
    }

    /** Transforms the point (x, y, z) by [m]; the result is written to [out] (3 floats). */
    fun transformPoint(m: FloatArray, x: Float, y: Float, z: Float, out: FloatArray): FloatArray {
        out[0] = m[0] * x + m[4] * y + m[8] * z + m[12]
        out[1] = m[1] * x + m[5] * y + m[9] * z + m[13]
        out[2] = m[2] * x + m[6] * y + m[10] * z + m[14]
        return out
    }

    /** [out] = the inverse of [m] (any invertible 4x4). Returns [out]; identity if [m] can't be inverted. */
    fun invert(out: FloatArray, m: FloatArray): FloatArray {
        val a00 = m[0]; val a01 = m[1]; val a02 = m[2]; val a03 = m[3]
        val a10 = m[4]; val a11 = m[5]; val a12 = m[6]; val a13 = m[7]
        val a20 = m[8]; val a21 = m[9]; val a22 = m[10]; val a23 = m[11]
        val a30 = m[12]; val a31 = m[13]; val a32 = m[14]; val a33 = m[15]
        val b00 = a00 * a11 - a01 * a10; val b01 = a00 * a12 - a02 * a10; val b02 = a00 * a13 - a03 * a10
        val b03 = a01 * a12 - a02 * a11; val b04 = a01 * a13 - a03 * a11; val b05 = a02 * a13 - a03 * a12
        val b06 = a20 * a31 - a21 * a30; val b07 = a20 * a32 - a22 * a30; val b08 = a20 * a33 - a23 * a30
        val b09 = a21 * a32 - a22 * a31; val b10 = a21 * a33 - a23 * a31; val b11 = a22 * a33 - a23 * a32
        var det = b00 * b11 - b01 * b10 + b02 * b09 + b03 * b08 - b04 * b07 + b05 * b06
        if (det == 0f) return setIdentity(out)
        det = 1f / det
        out[0] = (a11 * b11 - a12 * b10 + a13 * b09) * det
        out[1] = (a02 * b10 - a01 * b11 - a03 * b09) * det
        out[2] = (a31 * b05 - a32 * b04 + a33 * b03) * det
        out[3] = (a22 * b04 - a21 * b05 - a23 * b03) * det
        out[4] = (a12 * b08 - a10 * b11 - a13 * b07) * det
        out[5] = (a00 * b11 - a02 * b08 + a03 * b07) * det
        out[6] = (a32 * b02 - a30 * b05 - a33 * b01) * det
        out[7] = (a20 * b05 - a22 * b02 + a23 * b01) * det
        out[8] = (a10 * b10 - a11 * b08 + a13 * b06) * det
        out[9] = (a01 * b08 - a00 * b10 - a03 * b06) * det
        out[10] = (a30 * b04 - a31 * b02 + a33 * b00) * det
        out[11] = (a21 * b02 - a20 * b04 - a23 * b00) * det
        out[12] = (a11 * b07 - a10 * b09 - a12 * b06) * det
        out[13] = (a00 * b09 - a01 * b07 + a02 * b06) * det
        out[14] = (a31 * b01 - a30 * b03 - a32 * b00) * det
        out[15] = (a20 * b03 - a21 * b01 + a22 * b00) * det
        return out
    }
}
