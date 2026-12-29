package app.wm.nativeplayer;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioMixerAttributes;
import android.media.AudioTrack;
import android.os.Build;
import java.util.List;

/**
 * Android 14+ (API 34+) Bit-Perfect USB DAC output for true Native DSD via DoP v1.1.
 * Uses Android's official AudioManager.MIXER_BEHAVIOR_BIT_PERFECT API so untouched
 * 24-bit/32-bit DoP frames flow directly to the USB DAC bypassing AudioFlinger's
 * mixer and resampler (zero root, zero static risk on non-bit-perfect outputs).
 */
public class WmDsdAudioTrack {
    private static AudioTrack activeTrack = null;
    private static AudioDeviceInfo activeUsbDevice = null;
    private static AudioAttributes activeAttrs = null;
    private static AudioManager activeAudioManager = null;
    private static int activeContainerBytes = 0;

    private static AudioDeviceInfo findUsbOutputDevice(AudioManager am) {
        if (am == null) {
            return null;
        }
        AudioDeviceInfo[] outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
        for (AudioDeviceInfo dev : outputs) {
            int t = dev.getType();
            if (t == AudioDeviceInfo.TYPE_USB_DEVICE || t == AudioDeviceInfo.TYPE_USB_HEADSET) {
                return dev;
            }
        }
        return null;
    }

    /**
     * Map the mixer-reported format to the small, explicitly supported DoP encoding set.
     * The annotation lets lint verify callers that require an AudioFormat.Encoding.
     */
    @AudioFormat.Encoding
    private static int dopContainerEncoding(AudioFormat format) {
        if (format == null) return AudioFormat.ENCODING_INVALID;
        switch (format.getEncoding()) {
            case AudioFormat.ENCODING_PCM_24BIT_PACKED:
                return AudioFormat.ENCODING_PCM_24BIT_PACKED;
            case AudioFormat.ENCODING_PCM_32BIT:
                return AudioFormat.ENCODING_PCM_32BIT;
            default:
                return AudioFormat.ENCODING_INVALID;
        }
    }

    /**
     * Probes whether a connected USB DAC supports Android 14+ Bit-Perfect DoP at `dopRate`.
     * Returns container bytes (`3` for 24-bit packed, `4` for 32-bit padded) or `0` if unsupported.
     */
    public static synchronized int openBitPerfectDop(Context ctx, int dopRate, int channels) {
        close();
        if (ctx == null || Build.VERSION.SDK_INT < 34) {
            return 0;
        }
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            AudioDeviceInfo usb = findUsbOutputDevice(am);
            if (am == null || usb == null) {
                return 0;
            }

            int chMask = (channels == 1)
                ? AudioFormat.CHANNEL_OUT_MONO
                : AudioFormat.CHANNEL_OUT_STEREO;

            List<AudioMixerAttributes> supported = am.getSupportedMixerAttributes(usb);
            AudioMixerAttributes chosen = null;
            int containerBytes = 0;

            // Prefer 32-bit container (24-in-32) or 24-bit packed bit-perfect at exact DoP rate
            for (AudioMixerAttributes attr : supported) {
                if (attr.getMixerBehavior() != AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT) {
                    continue;
                }
                AudioFormat fmt = attr.getFormat();
                if (fmt == null || fmt.getSampleRate() != dopRate || fmt.getChannelMask() != chMask) {
                    continue;
                }
                int enc = fmt.getEncoding();
                if (enc == AudioFormat.ENCODING_PCM_24BIT_PACKED) {
                    chosen = attr;
                    containerBytes = 3;
                    break;
                } else if (enc == AudioFormat.ENCODING_PCM_32BIT && chosen == null) {
                    chosen = attr;
                    containerBytes = 4;
                }
            }

            if (chosen == null || containerBytes == 0 || dopRate <= 0
                    || (channels != 1 && channels != 2)) {
                return 0;
            }

            // Reuse the exact format advertised by the selected bit-perfect mixer route.
            // This preserves the platform's @AudioFormat.Encoding constant contract and
            // avoids converting a validated encoding into an unannotated integer.
            AudioFormat selectedFormat = chosen.getFormat();
            @AudioFormat.Encoding int encoding = dopContainerEncoding(selectedFormat);
            if (encoding == AudioFormat.ENCODING_INVALID) {
                return 0;
            }

            AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();

            // Record ownership before applying the OEM mixer override so every failure path
            // after this point can clear it through close().
            activeUsbDevice = usb;
            activeAttrs = attrs;
            activeAudioManager = am;
            if (!am.setPreferredMixerAttributes(attrs, usb, chosen)) {
                close();
                return 0;
            }

            int minBuf = AudioTrack.getMinBufferSize(dopRate, chMask, encoding);
            if (minBuf <= 0) {
                close();
                return 0;
            }
            long requestedBytes = Math.max((long) minBuf * 4L,
                (long) dopRate * channels * containerBytes / 4L);
            if (requestedBytes > Integer.MAX_VALUE) {
                close();
                return 0;
            }

            AudioTrack track = new AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(selectedFormat)
                .setBufferSizeInBytes((int) requestedBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();

            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                track.release();
                close();
                return 0;
            }
            if (!track.setPreferredDevice(usb)) {
                track.release();
                close();
                return 0;
            }
            activeTrack = track;
            track.setVolume(1.0f);
            track.play();

            activeContainerBytes = containerBytes;
            return containerBytes;
        } catch (Throwable ignored) {
            close();
            return 0;
        }
    }

    public static synchronized int writeBytes(byte[] data) {
        if (activeTrack == null || data == null || data.length == 0) {
            return -1;
        }
        try {
            return activeTrack.write(data, 0, data.length, AudioTrack.WRITE_BLOCKING);
        } catch (Throwable ignored) {
            return -1;
        }
    }

    public static synchronized void pause() {
        if (activeTrack != null) {
            try {
                activeTrack.pause();
            } catch (Throwable ignored) {
            }
        }
    }

    public static synchronized void resume() {
        if (activeTrack != null) {
            try {
                activeTrack.play();
            } catch (Throwable ignored) {
            }
        }
    }

    public static synchronized void flush() {
        if (activeTrack != null) {
            try {
                activeTrack.pause();
                activeTrack.flush();
                activeTrack.play();
            } catch (Throwable ignored) {
            }
        }
    }

    public static synchronized long getPlaybackFrames() {
        if (activeTrack == null) {
            return 0L;
        }
        try {
            return activeTrack.getPlaybackHeadPosition() & 0xFFFFFFFFL;
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    public static synchronized void close() {
        if (activeTrack != null) {
            try {
                activeTrack.pause();
                activeTrack.flush();
                activeTrack.stop();
            } catch (Throwable ignored) {
            }
            try {
                activeTrack.release();
            } catch (Throwable ignored) {
            }
            activeTrack = null;
        }
        if (Build.VERSION.SDK_INT >= 34 && activeAudioManager != null && activeAttrs != null && activeUsbDevice != null) {
            try {
                activeAudioManager.clearPreferredMixerAttributes(activeAttrs, activeUsbDevice);
            } catch (Throwable ignored) {
            }
        }
        activeUsbDevice = null;
        activeAttrs = null;
        activeAudioManager = null;
        activeContainerBytes = 0;
    }
}
