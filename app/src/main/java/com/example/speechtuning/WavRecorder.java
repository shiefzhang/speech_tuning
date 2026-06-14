package com.example.speechtuning;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public class WavRecorder {
    private static final int SAMPLE_RATE = 16000;
    private static final int CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO;
    private static final int AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT;
    private static final int CHANNEL_COUNT = 1;
    private static final int BITS_PER_SAMPLE = 16;

    private final File outputFile;
    private AudioRecord audioRecord;
    private Thread worker;
    private volatile boolean recording;
    private int bytesWritten;

    public WavRecorder(File outputFile) {
        this.outputFile = outputFile;
    }

    public void start() throws IOException {
        int minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT);
        if (minBuffer <= 0) {
            throw new IOException("设备不支持 16kHz 单声道 PCM 录音");
        }
        int bufferSize = Math.max(minBuffer, SAMPLE_RATE);
        audioRecord = new AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                CHANNEL_CONFIG,
                AUDIO_FORMAT,
                bufferSize
        );
        if (audioRecord.getState() != AudioRecord.STATE_INITIALIZED) {
            throw new IOException("AudioRecord 初始化失败");
        }

        bytesWritten = 0;
        writeEmptyHeader();
        recording = true;
        audioRecord.startRecording();
        worker = new Thread(() -> recordLoop(bufferSize), "wav-recorder");
        worker.start();
    }

    public void stop() throws IOException {
        recording = false;
        if (audioRecord != null) {
            audioRecord.stop();
        }
        if (worker != null) {
            try {
                worker.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            worker = null;
        }
        updateHeader();
    }

    public void release() {
        recording = false;
        if (audioRecord != null) {
            audioRecord.release();
            audioRecord = null;
        }
    }

    private void recordLoop(int bufferSize) {
        byte[] buffer = new byte[bufferSize];
        try (RandomAccessFile file = new RandomAccessFile(outputFile, "rw")) {
            file.seek(44);
            while (recording) {
                int read = audioRecord.read(buffer, 0, buffer.length);
                if (read > 0) {
                    file.write(buffer, 0, read);
                    bytesWritten += read;
                }
            }
        } catch (IOException ignored) {
        }
    }

    private void writeEmptyHeader() throws IOException {
        File parent = outputFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("无法创建录音目录");
        }
        try (RandomAccessFile file = new RandomAccessFile(outputFile, "rw")) {
            file.setLength(0);
            file.write(new byte[44]);
        }
    }

    private void updateHeader() throws IOException {
        int byteRate = SAMPLE_RATE * CHANNEL_COUNT * BITS_PER_SAMPLE / 8;
        int blockAlign = CHANNEL_COUNT * BITS_PER_SAMPLE / 8;
        int riffChunkSize = 36 + bytesWritten;

        try (RandomAccessFile file = new RandomAccessFile(outputFile, "rw")) {
            file.seek(0);
            file.writeBytes("RIFF");
            writeLittleEndianInt(file, riffChunkSize);
            file.writeBytes("WAVE");
            file.writeBytes("fmt ");
            writeLittleEndianInt(file, 16);
            writeLittleEndianShort(file, (short) 1);
            writeLittleEndianShort(file, (short) CHANNEL_COUNT);
            writeLittleEndianInt(file, SAMPLE_RATE);
            writeLittleEndianInt(file, byteRate);
            writeLittleEndianShort(file, (short) blockAlign);
            writeLittleEndianShort(file, (short) BITS_PER_SAMPLE);
            file.writeBytes("data");
            writeLittleEndianInt(file, bytesWritten);
        }
    }

    private void writeLittleEndianInt(RandomAccessFile file, int value) throws IOException {
        file.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array());
    }

    private void writeLittleEndianShort(RandomAccessFile file, short value) throws IOException {
        file.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(value).array());
    }
}
