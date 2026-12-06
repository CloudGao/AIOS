package os.aios.codex;

/** Canonical mono 16 kHz PCM16 WAV; the input is already little endian. */
final class SpeechWav {
    static byte[] encode(byte[] pcm){
        if(pcm.length>960000||(pcm.length&1)!=0)throw new IllegalArgumentException("pcm_capacity");
        java.nio.ByteBuffer out=java.nio.ByteBuffer.allocate(44+pcm.length).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        out.putInt(0x46464952).putInt(36+pcm.length).putInt(0x45564157).putInt(0x20746d66).putInt(16);
        out.putShort((short)1).putShort((short)1).putInt(16000).putInt(32000).putShort((short)2).putShort((short)16);
        out.putInt(0x61746164).putInt(pcm.length).put(pcm);return out.array();
    }
}
