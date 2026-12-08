package com.techpoint.opentv.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Lightweight PCM-16 dynamic range compressor + sub-bass trim for Night Mode ("voces claras").
 * Works on every Android / Fire OS device (API 23+, zero extra RAM or external libraries):
 * - When [enabled] is false, passes buffers through untouched (zero CPU overhead).
 * - When [enabled] is true, trims low rumble (< ~110 Hz), lifts quiet dialogue (~+5.5 dB) and
 *   compresses loud peaks (explosions / music) with a soft limiter so nothing clips.
 */
@androidx.media3.common.util.UnstableApi
class NightModeAudioProcessor : BaseAudioProcessor() {

    @Volatile
    var enabled: Boolean = false

    private var channelCount = 2
    private var sampleRate = 48_000
    private var hpAlpha = 0.985f
    private var attackCoeff = 0.01f
    private var releaseCoeff = 0.0005f

    private val prevIn = FloatArray(8)
    private val prevOut = FloatArray(8)
    private var env = 0f

    // On-demand 20 ms RMS voice-energy capture for automatic subtitle sync (zero cost when idle).
    @Volatile
    private var voiceCaptureActive = false
    private val voiceLock = Any()
    private val voiceFrames = FloatArray(1500) // up to 30 s @ 50 Hz (6 KB)
    private var voiceCount = 0
    private var voiceAccSq = 0.0
    private var voiceAccSamples = 0

    fun startVoiceCapture() {
        synchronized(voiceLock) {
            voiceCount = 0
            voiceAccSq = 0.0
            voiceAccSamples = 0
            voiceCaptureActive = true
        }
    }

    fun stopVoiceCapture(): FloatArray {
        synchronized(voiceLock) {
            voiceCaptureActive = false
            return voiceFrames.copyOf(voiceCount)
        }
    }

    private fun sampleVoiceEnergy(buf: ByteBuffer, startPos: Int, byteLen: Int) {
        if (!voiceCaptureActive) return
        val ch = channelCount
        val totalFrames = byteLen / (2 * ch)
        if (totalFrames <= 0) return
        val samplesPerBin = (sampleRate / 50).coerceAtLeast(1) // 20 ms
        synchronized(voiceLock) {
            if (!voiceCaptureActive || voiceCount >= voiceFrames.size) return
            // PCM16 from Media3 is little-endian; read bytes explicitly so capture is device/order independent.
            var pos = startPos
            for (f in 0 until totalFrames) {
                // Average channels to mono for stable speech energy.
                var mono = 0.0
                for (c in 0 until ch) {
                    val i = pos + c * 2
                    val lo = buf.get(i).toInt() and 0xff
                    val hi = buf.get(i + 1).toInt()
                    val sample = ((hi shl 8) or lo).toShort().toInt()
                    mono += sample.toDouble() / 32768.0
                }
                mono /= ch.toDouble()
                voiceAccSq += mono * mono
                voiceAccSamples++
                if (voiceAccSamples >= samplesPerBin) {
                    if (voiceCount < voiceFrames.size) {
                        voiceFrames[voiceCount++] = sqrt(voiceAccSq / voiceAccSamples.toDouble()).toFloat()
                    }
                    voiceAccSq = 0.0
                    voiceAccSamples = 0
                    if (voiceCount >= voiceFrames.size) {
                        voiceCaptureActive = false
                        break
                    }
                }
                pos += ch * 2
            }
        }
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        channelCount = inputAudioFormat.channelCount.coerceIn(1, 8)
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8_000)
        // 1-pole high-pass around 110 Hz to tame sub-bass explosion rumble.
        val rc = 1.0 / (2.0 * Math.PI * 110.0)
        val dt = 1.0 / sampleRate.toDouble()
        hpAlpha = (rc / (rc + dt)).toFloat()
        // Envelope follower (~6 ms attack, ~220 ms release).
        attackCoeff = (1.0 - exp(-1.0 / (0.006 * sampleRate))).toFloat()
        releaseCoeff = (1.0 - exp(-1.0 / (0.220 * sampleRate))).toFloat()
        return inputAudioFormat
    }

    override fun isActive(): Boolean = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        if (voiceCaptureActive) {
            sampleVoiceEnergy(inputBuffer, inputBuffer.position(), remaining)
        }

        val out = replaceOutputBuffer(remaining)
        if (!enabled) {
            out.put(inputBuffer)
            out.flip()
            return
        }

        val ch = channelCount
        val frames = remaining / (2 * ch)
        val threshold = 0.14f // ~ -17 dBFS
        val makeup = 1.85f    // ~ +5.3 dB on quiet dialogue
        val invRatioMinusOne = 1f - (1f / 6f) // 6:1 compression ratio

        for (f in 0 until frames) {
            var framePeak = 0f
            val basePos = inputBuffer.position()
            for (c in 0 until ch) {
                val s = inputBuffer.getShort(basePos + c * 2) / 32768f
                val hp = hpAlpha * (prevOut[c] + s - prevIn[c])
                prevIn[c] = s
                prevOut[c] = hp
                val a = abs(hp)
                if (a > framePeak) framePeak = a
            }
            val coeff = if (framePeak > env) attackCoeff else releaseCoeff
            env += coeff * (framePeak - env)

            val gain = if (env > threshold) {
                makeup * (threshold / env).toDouble().pow(invRatioMinusOne.toDouble()).toFloat()
            } else {
                makeup
            }

            for (c in 0 until ch) {
                // Soft-clip via tanh so loud transients stay clean without harsh digital clipping.
                val shaped = tanh((prevOut[c] * gain).toDouble()).toFloat()
                val pcm = (shaped * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                out.putShort(pcm)
            }
            inputBuffer.position(basePos + ch * 2)
        }
        out.flip()
    }

    override fun onFlush() {
        prevIn.fill(0f)
        prevOut.fill(0f)
        env = 0f
    }

    override fun onReset() {
        onFlush()
    }
}
