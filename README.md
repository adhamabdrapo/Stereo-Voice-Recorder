# 🎙️ Stereo Recorder Pro

A high-fidelity, dual-channel stereo audio recorder and playback suite for Android. Built with modern Kotlin, Room, native PCM audio processing, real-time waveform visualization, a 5-band equalizer with loudness enhancement, and Google Play Billing.

---

## 🌟 Key Features

### 🎧 Dual-Channel Stereo & Lossless Audio
* **True Stereo Recording**: Captures independent Left and Right audio channels on stereo-capable devices, with automatic mono fallback.
* **Format Flexibility**:
  * **WAV (Lossless PCM)**: Studio-quality, uncompressed audio with on-the-fly RIFF header compilation.
  * **M4A (AAC)**: High-efficiency, crystal-clear compressed audio via hardware `MediaCodec`.
  * **3GP**: Lightweight format optimized for speech and quick voice memos.
* **Hardware Mic Gain / Volume Boost (+0 dB to +24 dB)**: Real-time 16-bit PCM amplitude gain multiplier for capturing quiet environments or soft voices without clipping.
* **Customizable Audio Profiles**: Adjust sample rates (e.g., 44.1 kHz, 48 kHz) and bitrates up to 320 kbps.

### 🌊 Real-Time Stereo Waveform Visualizer
* **Dual-Lane Visualization**: Live split-channel waveform visualization distinguishing Left and Right audio dynamics.
* **Calibrated Dynamics**: Tuned sensitivity curve with dedicated peak headroom to prevent waveform saturation.
* **Interactive Playback Scrubber**: Visual timeline waveform rendering inside the audio player for precise seeking.

### 🎛️ Studio Player, 5-Band Equalizer & Loudness Enhancer
* **5-Band Graphic Equalizer**: Real-time frequency response control (60 Hz – 14 kHz) with smooth decibel scaling.
* **Audio Presets**: Pre-configured equalizer tunings including:
  * Flat
  * Voice Boost (optimized for podcasts and voice recordings)
  * Bass Boost
  * Treble Boost
  * Rock & Pop
* **Loudness Enhancer (+0 dB to +18 dB)**: Built-in DSP amplifier to boost playback loudness on device speakers or headphones.

### ✂️ Built-in Audio Trimmer
* **Lossless WAV Trimming**: Direct chunk-level PCM trimming preserving pristine studio quality without re-encoding.
* **AAC/M4A Trimmer**: Fast stream cutting powered by `MediaExtractor` and `MediaMuxer`.

### 📂 Gallery & Library Management
* **Room Database**: Fast SQLite storage of recording metadata (duration, file size, timestamps, sample rates, file paths).
* **File Management**: In-app rename, delete, batch playback, and secure system sharing via Android `FileProvider`.

### 🛡️ Background Foreground Service
* **Rock-Solid Background Capture**: Powered by `RecordingService` using `foregroundServiceType="microphone"`.
* **Lock Screen & Background Resilient**: Runs reliably with the screen off or when navigating to other applications.
* **Dynamic Notifications**: Real-time recording status and duration display in the Android notification drawer.

### 💎 In-App Purchases & Clean Monetization
* **Google Play Billing v8.0.0**: Seamless one-tap upgrade to Premium (`remove_ads_premium`) with instant purchase restoration.
* **AdMob Integration**: Banner, Interstitial, and App Open ads with smart lifecycle guards (`isBillingFlowActive`) to prevent ads from interrupting checkout flows.

---

## 🏗️ Architecture & Tech Stack

```mermaid
graph TD
    UI[MainActivity / UI Layer] -->|Start / Pause / Stop| RS[RecordingService]
    UI -->|Settings & Mic Gain| SP[SharedPreferences]
    RS -->|Audio Capture| AR[android.media.AudioRecord]
    AR -->|16-bit PCM Buffer| DSP[PCM Gain & Channel Splitter]
    DSP -->|Amplitudes| WV[WaveformView]
    DSP -->|Stream| ENC[WAV / AAC M4A / 3GP Encoder]
    ENC -->|Saved File| DB[(Room Database)]
    DB --> GA[GalleryActivity]
    GA -->|Play| AP[AudioPlayerActivity]
    AP --> EQ[5-Band Equalizer & LoudnessEnhancer]
    GA -->|Edit| AT[AudioTrimmer]
```

* **Language**: Kotlin 2.1+ / Java 21
* **Minimum SDK**: API 24 (Android 7.0 Nougat)
* **Target / Compile SDK**: API 36 (Android 16)
* **Persistence**: Room Database 2.6.1 + KSP
* **Audio Engine**: Low-level `android.media.AudioRecord`, `android.media.audiofx.Equalizer`, `android.media.audiofx.LoudnessEnhancer`
* **Google Play Billing**: Google Play Billing Library 8.0.0
* **Google Mobile Ads**: Google Play Services Ads 23.0.0

---

## 📁 Project Structure

```
app/src/main/
├── AndroidManifest.xml              # Permissions, Services, Activities, FileProvider
├── java/com/revapps/stereorecorder/
│   ├── StereoRecorderApp.kt         # Application class & AdMob lifecycle supervisor
│   ├── MainActivity.kt              # Primary UI, stereo visualizer, recording controller
│   ├── RecordingService.kt          # Foreground microphone service, PCM encoder
│   ├── WaveformView.kt              # Dual-lane stereo real-time audio visualizer
│   ├── WaveformRendererView.kt      # Playback waveform visualizer & seek scrubber
│   ├── AudioPlayerActivity.kt       # Audio player with 5-band EQ & LoudnessEnhancer
│   ├── AudioTrimmer.kt              # Lossless WAV & M4A chunk cutting utility
│   ├── GalleryActivity.kt           # Recording browser & file actions
│   ├── Adapter.kt                   # RecyclerView adapter for saved tracks
│   ├── AppDatabase.kt               # Room database configuration
│   ├── AudioRecord.kt               # Room entity representing recorded audio files
│   ├── AudioRecordDao.kt            # Room DAO for querying, deleting, updating
│   ├── AppOpenAdManager.kt          # AdMob lifecycle and billing guard
│   └── Timer.kt                     # Accurate millisecond recording timer
└── res/                             # Layouts, vector drawables, themes, and values
```

---

## 🚀 Getting Started

### Prerequisites
1. **Android Studio**: Android Studio Ladybug (2024.2+) or newer.
2. **JDK**: Java Development Kit (JDK) 21.
3. **Android SDK**: Android SDK Platforms 24 through 36 installed.

### Building & Running
1. Clone or open the project folder in Android Studio:
   ```bash
   git clone <repository-url>
   ```
2. Allow Gradle to synchronize dependencies.
3. Configure your Google AdMob Application ID and Play Billing credentials if deploying your own production flavor:
   * `app/src/main/AndroidManifest.xml` (`APPLICATION_ID` meta-data)
   * `app/src/main/res/values/strings.xml` (`bannerid`, `interstitialid`)
4. Build and run on an Android device or emulator:
   * Run the `:app:assembleDebug` task or click **Run ▶** in Android Studio.

---

## 🔒 Permissions Used

| Permission | Purpose |
| :--- | :--- |
| `RECORD_AUDIO` | Required to capture microphone audio. |
| `MODIFY_AUDIO_SETTINGS` | Required to adjust audio recording sources and sample rates. |
| `FOREGROUND_SERVICE` | Required to maintain recording uninterrupted in the background. |
| `FOREGROUND_SERVICE_MICROPHONE` | Android 14+ compliant foreground service microphone type. |
| `POST_NOTIFICATIONS` | Android 13+ runtime permission to display active recording controls. |
| `WAKE_LOCK` | Keeps CPU active during recording sessions with screen turned off. |
| `com.android.vending.BILLING` | Enables in-app purchase for Ad-Free Premium upgrade. |

---

## 📄 License

This project is licensed under the [MIT License](LICENSE) (or proprietary as configured by the project owner).
