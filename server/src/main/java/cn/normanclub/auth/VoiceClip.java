package cn.normanclub.auth;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Base64;
import cn.normanclub.common.ApiException;
import static cn.normanclub.common.ApiException.require;

/** Only accept mono 16-bit little-endian PCM at 16 kHz. Construct the WAV header ourselves. */
record VoiceClip(byte[] wav, int durationMs) {
    static final int MAX_BASE64 = 640_000;
    static VoiceClip decode(String pcm) {
        byte[] samples;
        try {
            samples = Base64.getDecoder().decode(pcm);
        } catch (IllegalArgumentException error) {
            throw new ApiException(400,"语音编码不正确");
        }
        int bytes = samples.length;
        require(bytes >= 32 && bytes % 2 == 0 && bytes <= 480_000,400,"请录制不超过 15 秒的语音");
        var wav = ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN);
        wav.put((byte)'R').put((byte)'I').put((byte)'F').put((byte)'F').putInt(36 + bytes);
        wav.put("WAVEfmt ".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt(16);
        wav.putShort((short)1).putShort((short)1).putInt(16_000).putInt(32_000).putShort((short)2).putShort((short)16);
        wav.put("data".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt(bytes).put(samples);
        return new VoiceClip(wav.array(), (bytes + 31) / 32);
    }
}
