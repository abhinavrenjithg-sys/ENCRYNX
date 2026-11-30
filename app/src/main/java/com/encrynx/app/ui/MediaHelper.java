package com.encrynx.app.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.media.MediaDataSource;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

import com.encrynx.app.bluetooth.MediaTransfer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;

/** Photo compression, voice recording and in-memory voice playback for the chat screen. */
public final class MediaHelper {

    private static final String TAG = "EncrynxMedia";
    /** Longest side of a sent photo, in pixels. */
    private static final int MAX_PHOTO_SIDE = 1280;
    /** Aim for photos under this size so they send in a few seconds over Bluetooth. */
    private static final int TARGET_PHOTO_BYTES = 350 * 1024;

    private MediaHelper() {
    }

    // ------------------------------------------------------------------ photos

    /**
     * Reads a picked image, fixes its rotation, resizes it and re-encodes it as JPEG. Re-encoding
     * also drops the original file's metadata (GPS location, camera details).
     */
    public static byte[] compressPhoto(Context context, Uri uri) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(in, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new IOException("Not an image");
        }
        int sample = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_PHOTO_SIDE) {
            sample *= 2;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        Bitmap bmp;
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            bmp = BitmapFactory.decodeStream(in, null, opts);
        }
        if (bmp == null) {
            throw new IOException("Could not read the image");
        }
        int rotation = 0;
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in != null) {
                int o = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL);
                rotation = o == ExifInterface.ORIENTATION_ROTATE_90 ? 90
                        : o == ExifInterface.ORIENTATION_ROTATE_180 ? 180
                        : o == ExifInterface.ORIENTATION_ROTATE_270 ? 270 : 0;
            }
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "no EXIF orientation", e);
        }
        float scale = Math.min(1f, MAX_PHOTO_SIDE / (float) Math.max(bmp.getWidth(), bmp.getHeight()));
        if (scale < 1f || rotation != 0) {
            Matrix m = new Matrix();
            m.postScale(scale, scale);
            m.postRotate(rotation);
            Bitmap t = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
            if (t != bmp) {
                bmp.recycle();
                bmp = t;
            }
        }
        byte[] out = null;
        for (int quality : new int[]{82, 70, 58, 45}) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, quality, buf);
            out = buf.toByteArray();
            if (out.length <= TARGET_PHOTO_BYTES) {
                break;
            }
        }
        bmp.recycle();
        if (out == null || out.length > MediaTransfer.MAX_FILE_BYTES) {
            throw new IOException("Photo is too large even after compression");
        }
        return out;
    }

    /** Decodes a photo for display, sampled down so its longest side is about maxSide pixels. */
    public static Bitmap decodeSampled(byte[] jpeg, int maxSide) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, bounds);
        int sample = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) {
            sample *= 2;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        return BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, opts);
    }

    // ------------------------------------------------------------------ voice recording

    /** Records one voice note (AAC in an MP4 container) to a temporary file in the app's cache. */
    public static final class VoiceRecorder {
        public interface OnLimitReached {
            void onLimitReached();
        }

        private final File file;
        private MediaRecorder recorder;
        private long startedAt;

        public VoiceRecorder(Context context) {
            file = new File(context.getCacheDir(), "voice-note.m4a");
        }

        @SuppressWarnings("deprecation")
        public void start(Context context, final OnLimitReached onLimit) throws IOException {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
            recorder = Build.VERSION.SDK_INT >= 31 ? new MediaRecorder(context) : new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioChannels(1);
            recorder.setAudioSamplingRate(22050);
            recorder.setAudioEncodingBitRate(32000);
            recorder.setMaxDuration((int) MediaTransfer.MAX_VOICE_MS);
            recorder.setOutputFile(file.getAbsolutePath());
            recorder.setOnInfoListener((mr, what, extra) -> {
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED && onLimit != null) {
                    onLimit.onLimitReached();
                }
            });
            try {
                recorder.prepare();
                recorder.start();
            } catch (IOException | RuntimeException e) {
                release();
                throw new IOException("Could not start the microphone", e);
            }
            startedAt = SystemClock.elapsedRealtime();
        }

        public boolean isRecording() {
            return recorder != null;
        }

        public long elapsedMs() {
            return recorder == null ? 0 : SystemClock.elapsedRealtime() - startedAt;
        }

        /** Stops and returns the recording, or null if it was too short to keep. */
        public Result stop() {
            if (recorder == null) {
                return null;
            }
            long duration = Math.min(MediaTransfer.MAX_VOICE_MS, elapsedMs());
            boolean ok = true;
            try {
                recorder.stop();
            } catch (RuntimeException e) {
                ok = false; // stop() throws if nothing was recorded
            }
            release();
            try {
                if (!ok || duration < 700 || !file.exists()) {
                    return null;
                }
                byte[] data = readAll(file);
                return data.length == 0 || data.length > MediaTransfer.MAX_FILE_BYTES ? null : new Result(data, duration);
            } catch (IOException e) {
                return null;
            } finally {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        }

        public void cancel() {
            if (recorder != null) {
                try {
                    recorder.stop();
                } catch (RuntimeException ignored) {
                }
                release();
            }
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }

        private void release() {
            if (recorder != null) {
                recorder.release();
                recorder = null;
            }
        }

        public static final class Result {
            public final byte[] data;
            public final long durationMs;

            Result(byte[] data, long durationMs) {
                this.data = data;
                this.durationMs = durationMs;
            }
        }
    }

    private static byte[] readAll(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    // ------------------------------------------------------------------ voice playback

    /** Plays decrypted audio straight from memory, so no plaintext file is written. */
    public static final class VoicePlayer {
        private MediaPlayer player;
        private String playingId;

        public String playingId() {
            return playingId;
        }

        public void play(String messageId, byte[] audio, final Runnable onDone) throws IOException {
            stop();
            MediaPlayer mp = new MediaPlayer();
            mp.setDataSource(new BytesDataSource(audio));
            mp.setOnCompletionListener(p -> {
                stop();
                if (onDone != null) onDone.run();
            });
            mp.prepare();
            mp.start();
            player = mp;
            playingId = messageId;
        }

        public void stop() {
            if (player != null) {
                try {
                    player.stop();
                } catch (RuntimeException ignored) {
                }
                player.release();
                player = null;
            }
            playingId = null;
        }
    }

    private static final class BytesDataSource extends MediaDataSource {
        private final byte[] data;

        BytesDataSource(byte[] data) {
            this.data = data;
        }

        @Override
        public int readAt(long position, byte[] buffer, int offset, int size) {
            if (position >= data.length) {
                return -1;
            }
            int n = (int) Math.min(size, data.length - position);
            System.arraycopy(data, (int) position, buffer, offset, n);
            return n;
        }

        @Override
        public long getSize() {
            return data.length;
        }

        @Override
        public void close() {
        }
    }
}
