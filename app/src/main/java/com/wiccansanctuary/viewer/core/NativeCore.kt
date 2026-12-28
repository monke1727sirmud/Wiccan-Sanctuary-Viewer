package com.wiccansanctuary.viewer.core

/**
 * Doorway to the C/C++ native core (libwiccan_core.so), built from
 * app/src/main/cpp. Stage 2 uses it for real: LLUDP zerocoding in
 * the protocol layer runs in the native core on device, with the
 * pure Kotlin codec as a fallback if the library cannot load.
 *
 * Nothing here throws: a missing library, a linkage error, or a
 * native call returning null all fall back safely instead of
 * crashing the app.
 */
object NativeCore {
    private val loaded: Boolean = loadNative()

    private fun loadNative(): Boolean = try {
        System.loadLibrary("wiccan_core")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    } catch (_: Exception) {
        false
    }

    val isLoaded: Boolean get() = loaded

    fun version(): String {
        if (!loaded) return "native core not loaded"
        return try {
            nativeVersion()
        } catch (_: UnsatisfiedLinkError) {
            "native core not loaded"
        } catch (_: Exception) {
            "native core not loaded"
        }
    }

    /** Returns "ok" or a short reason the shader source failed the check. */
    fun checkShader(source: String): String {
        if (!loaded) return "native core not loaded"
        return try {
            nativeCheckShader(source)
        } catch (_: UnsatisfiedLinkError) {
            "native core not loaded"
        } catch (_: Exception) {
            "native core not loaded"
        }
    }

    /**
     * The zerocode codec the circuit uses: native core when
     * loaded, Kotlin fallback otherwise. A native call failure
     * (including a null return, which Kotlin surfaces as a
     * NullPointerException for the non-null encode) also falls
     * back instead of breaking the circuit.
     */
    val zerocodeCodec: Lludp.ZerocodeCodec = object : Lludp.ZerocodeCodec {
        override fun encode(data: ByteArray): ByteArray {
            if (!loaded) return Lludp.KotlinZerocode.encode(data)
            return try {
                nativeZerocodeEncode(data)
            } catch (_: UnsatisfiedLinkError) {
                Lludp.KotlinZerocode.encode(data)
            } catch (_: Exception) {
                Lludp.KotlinZerocode.encode(data)
            }
        }

        override fun decode(data: ByteArray): ByteArray? {
            if (!loaded) return Lludp.KotlinZerocode.decode(data)
            return try {
                nativeZerocodeDecode(data)
            } catch (_: UnsatisfiedLinkError) {
                Lludp.KotlinZerocode.decode(data)
            } catch (_: Exception) {
                Lludp.KotlinZerocode.decode(data)
            }
        }
    }

    private external fun nativeVersion(): String
    private external fun nativeCheckShader(source: String): String
    private external fun nativeZerocodeEncode(data: ByteArray): ByteArray
    private external fun nativeZerocodeDecode(data: ByteArray): ByteArray?
}
