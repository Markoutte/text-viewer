package com.markoutte.textviewer;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;

/** Decodes a recording into 16 kHz mono float PCM as expected by whisper.cpp. */
final class AudioPcmDecoder {
    private static final int TARGET_SAMPLE_RATE = 16000;

    private AudioPcmDecoder() {
    }

    static float[] decodeToFloat16k(String path) throws IOException {
        if (path == null || path.isEmpty()) throw new IOException("Missing audio file");
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec codec = null;
        try {
            extractor.setDataSource(path);
            int trackIndex = -1;
            MediaFormat format = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat candidate = extractor.getTrackFormat(i);
                String mime = candidate.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    trackIndex = i;
                    format = candidate;
                    break;
                }
            }
            if (trackIndex < 0 || format == null) {
                throw new IOException("No audio track");
            }
            String mime = format.getString(MediaFormat.KEY_MIME);
            if (mime == null) throw new IOException("Unknown audio format");
            int sampleRate = format.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                    ? format.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int channels = format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;
            if (sampleRate <= 0) sampleRate = 44100;
            if (channels <= 0) channels = 1;

            extractor.selectTrack(trackIndex);
            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(format, null, null, 0);
            codec.start();

            final FloatBuilder output = new FloatBuilder();
            final double[] step = {sampleRate / (double) TARGET_SAMPLE_RATE};
            final double[] nextOutput = {0.0};
            final long[] frameIndex = {0L};
            final float[] previous = {0f};
            final int[] channelCount = {channels};

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false;
            boolean outputDone = false;
            while (!outputDone) {
                if (!inputDone) {
                    int inputIndex = codec.dequeueInputBuffer(10000);
                    if (inputIndex >= 0) {
                        ByteBuffer input = codec.getInputBuffer(inputIndex);
                        int size = input == null ? -1 : extractor.readSampleData(input, 0);
                        if (size < 0) {
                            codec.queueInputBuffer(inputIndex, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(inputIndex, 0, size,
                                    extractor.getSampleTime(), 0);
                            extractor.advance();
                        }
                    }
                }

                int outputIndex = codec.dequeueOutputBuffer(info, 10000);
                if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat outFormat = codec.getOutputFormat();
                    if (outFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        int rate = outFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                        if (rate > 0) step[0] = rate / (double) TARGET_SAMPLE_RATE;
                    }
                    if (outFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        int count = outFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                        if (count > 0) channelCount[0] = count;
                    }
                } else if (outputIndex >= 0) {
                    ByteBuffer buffer = codec.getOutputBuffer(outputIndex);
                    if (buffer != null && info.size > 0) {
                        buffer.order(ByteOrder.LITTLE_ENDIAN);
                        buffer.position(info.offset);
                        buffer.limit(info.offset + info.size);
                        ShortBuffer shorts = buffer.asShortBuffer();
                        int ch = Math.max(1, channelCount[0]);
                        int frames = shorts.remaining() / ch;
                        for (int frame = 0; frame < frames; frame++) {
                            int sum = 0;
                            for (int c = 0; c < ch; c++) sum += shorts.get();
                            float mono = sum / (32768f * ch);
                            long index = frameIndex[0];
                            if (index == 0) {
                                if (nextOutput[0] <= 0.0) {
                                    output.add(mono);
                                    nextOutput[0] += step[0];
                                }
                                previous[0] = mono;
                                frameIndex[0] = 1;
                                continue;
                            }
                            while (nextOutput[0] <= index) {
                                double t = nextOutput[0] - (index - 1);
                                if (t < 0.0) t = 0.0;
                                else if (t > 1.0) t = 1.0;
                                output.add((float) (previous[0] + (mono - previous[0]) * t));
                                nextOutput[0] += step[0];
                            }
                            previous[0] = mono;
                            frameIndex[0] = index + 1;
                        }
                    }
                    codec.releaseOutputBuffer(outputIndex, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true;
                    }
                }
            }
            return output.toArray();
        } catch (Exception e) {
            throw e instanceof IOException ? (IOException) e
                    : new IOException(e.getMessage() == null ? e.toString() : e.getMessage(), e);
        } finally {
            if (codec != null) {
                try {
                    codec.stop();
                } catch (Exception ignored) {
                    // Decoder may not have started.
                }
                try {
                    codec.release();
                } catch (Exception ignored) {
                    // Ignore cleanup failures.
                }
            }
            try {
                extractor.release();
            } catch (Exception ignored) {
                // Ignore cleanup failures.
            }
        }
    }

    private static final class FloatBuilder {
        private float[] data = new float[16000];
        private int size;

        void add(float value) {
            if (size == data.length) {
                float[] next = new float[data.length + (data.length >> 1) + 1024];
                System.arraycopy(data, 0, next, 0, size);
                data = next;
            }
            data[size++] = value;
        }

        float[] toArray() {
            float[] result = new float[size];
            System.arraycopy(data, 0, result, 0, size);
            return result;
        }
    }
}
