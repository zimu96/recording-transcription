package it.zimu96.recordingtranscription

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Converte il WAV registrato nel formato scelto. Usa i codificatori del telefono (AAC, Opus) e LAME per l'MP3. */
object Converti {

    fun esegui(c: Context, wav: File, p: Preset, dest: OutputStream, progresso: (Float) -> Unit) {
        when (p.formato) {
            Formato.WAV -> copia(wav, dest, progresso)
            Formato.MP3 -> mp3(wav, dest, p.kbps, progresso)
            Formato.M4A -> conMuxer(
                c, wav, dest, MediaFormat.MIMETYPE_AUDIO_AAC, p.kbps,
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4, progresso
            )
            Formato.OGG -> conMuxer(
                c, wav, dest, MediaFormat.MIMETYPE_AUDIO_OPUS, p.kbps,
                MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG, progresso
            )
        }
    }

    /** Legge fino a [len] byte (si ferma prima solo a fine file); sempre un numero pari (campioni interi) */
    private fun leggi(inp: InputStream, buf: ByteArray, len: Int): Int {
        var tot = 0
        while (tot < len) {
            val n = inp.read(buf, tot, len - tot)
            if (n < 0) break
            tot += n
        }
        return tot and 1.inv()
    }

    private fun saltaIntestazione(inp: InputStream) {
        val h = ByteArray(Wav.HEADER)
        leggi(inp, h, h.size)
    }

    private fun copia(wav: File, dest: OutputStream, progresso: (Float) -> Unit) {
        val tot = wav.length().coerceAtLeast(1)
        var fatti = 0L
        val buf = ByteArray(1 shl 16)
        FileInputStream(wav).use { inp ->
            while (true) {
                val n = inp.read(buf)
                if (n < 0) break
                dest.write(buf, 0, n)
                fatti += n
                progresso(fatti.toFloat() / tot)
            }
        }
    }

    private fun mp3(wav: File, dest: OutputStream, kbps: Int, progresso: (Float) -> Unit) {
        val h = Lame.apri(Wav.SAMPLE_RATE, 1, kbps, 5)
        check(h != 0L) { "MP3: impostazioni non accettate" }
        try {
            val n = Wav.SAMPLE_RATE / 5
            val raw = ByteArray(n * 2)
            val pcm = ShortArray(n)
            val out = ByteArray(n * 5 / 4 + 7200)
            val tot = (wav.length() - Wav.HEADER).coerceAtLeast(1)
            var letti = 0L
            FileInputStream(wav).use { inp ->
                saltaIntestazione(inp)
                while (true) {
                    val r = leggi(inp, raw, raw.size)
                    if (r <= 0) break
                    val campioni = r / 2
                    ByteBuffer.wrap(raw, 0, r).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm, 0, campioni)
                    val k = Lame.codifica(h, pcm, campioni, out)
                    check(k >= 0) { "MP3: errore $k" }
                    dest.write(out, 0, k)
                    letti += r
                    progresso(letti.toFloat() / tot)
                }
            }
            val k = Lame.svuota(h, out)
            if (k > 0) dest.write(out, 0, k)
        } finally {
            Lame.chiudi(h)
        }
    }

    /** MediaMuxer scrive solo su file: codifico in un file temporaneo e poi lo copio nella destinazione */
    private fun conMuxer(
        c: Context, wav: File, dest: OutputStream, mime: String, kbps: Int,
        formatoMuxer: Int, progresso: (Float) -> Unit,
    ) {
        val tmp = File(c.cacheDir, "conversione.tmp")
        try {
            codifica(wav, tmp, mime, kbps, formatoMuxer, progresso)
            FileInputStream(tmp).use { it.copyTo(dest, 1 shl 16) }
        } finally {
            tmp.delete()
        }
    }

    private fun codifica(
        wav: File, out: File, mime: String, kbps: Int, formatoMuxer: Int, progresso: (Float) -> Unit,
    ) {
        val sr = Wav.SAMPLE_RATE
        val fmt = MediaFormat.createAudioFormat(mime, sr, 1).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, kbps * 1000)
            if (mime == MediaFormat.MIMETYPE_AUDIO_AAC) {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            }
        }
        val codec = MediaCodec.createEncoderByType(mime)
        try {
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val mux = MediaMuxer(out.path, formatoMuxer)
            try {
                var traccia = -1
                val tot = (wav.length() - Wav.HEADER).coerceAtLeast(1)
                var letti = 0L
                var campioni = 0L
                var fineIngresso = false
                val info = MediaCodec.BufferInfo()
                val tmp = ByteArray(1 shl 14)
                FileInputStream(wav).use { inp ->
                    saltaIntestazione(inp)
                    while (true) {
                        if (!fineIngresso) {
                            val i = codec.dequeueInputBuffer(10_000)
                            if (i >= 0) {
                                val b = codec.getInputBuffer(i)!!
                                b.clear()
                                val n = leggi(inp, tmp, minOf(b.remaining(), tmp.size) and 1.inv())
                                val pts = campioni * 1_000_000L / sr
                                if (n <= 0) {
                                    codec.queueInputBuffer(i, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    fineIngresso = true
                                } else {
                                    b.put(tmp, 0, n)
                                    codec.queueInputBuffer(i, 0, n, pts, 0)
                                    campioni += n / 2
                                    letti += n
                                    progresso(letti.toFloat() / tot)
                                }
                            }
                        }
                        val o = codec.dequeueOutputBuffer(info, 10_000)
                        if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            traccia = mux.addTrack(codec.outputFormat)
                            mux.start()
                        } else if (o >= 0) {
                            val ob = codec.getOutputBuffer(o)!!
                            val config = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                            if (!config && info.size > 0 && traccia >= 0) {
                                ob.position(info.offset)
                                ob.limit(info.offset + info.size)
                                mux.writeSampleData(traccia, ob, info)
                            }
                            codec.releaseOutputBuffer(o, false)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                        }
                    }
                }
                check(traccia >= 0) { "il codificatore del telefono non ha prodotto audio" }
                mux.stop()
            } finally {
                runCatching { mux.release() }
            }
        } finally {
            runCatching { codec.stop() }
            codec.release()
        }
    }
}
