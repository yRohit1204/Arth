# Arth (अर्थ): meaning of any word without leaving your app

An Android app that gives you a short meaning in **simple Indian English and everyday Hindi** right on top of whatever you are reading or watching. You don't have to open Chrome or scroll through long dictionary pages.

For example, if you select **procrastinate**, a card slides up over your app showing:

> **procrastinate** · *verb*
> **Meaning:** To keep delaying work you should do now
> **हिंदी में:** काम को बार-बार टालते रहना
> **Example:** Stop procrastinating, exams are next week!
> **Similar:** delay, put off

## Ways to open it

| Way | How | Best for |
|---|---|---|
| **1. Select text** | Long-press a word in any app → tap **Arth** in the menu (sometimes under ⋮) | Reading: Chrome, news, WhatsApp, PDFs |
| **…or "Web search"** | In apps whose menu has **Web search**: tap it once, pick **Arth → Always**. From then on it opens Arth | One tap, right in the menu |
| **2. Shake the phone** | A quick, firm shake. Arth opens on top, **pauses the video**, and **listens**: say the word you heard. Close it and the video carries on | YouTube and any video, even full screen |
| **Copy + shake** | Select a word → **Copy** → shake: the meaning shows straight away (anything copied in the last 90 s) | The fastest way in any app |
| **Notification** | Pull down the notification shade → **Look up** on Arth's notification | When shaking isn't handy |
| **3. Quick Settings tile** | Swipe down from the top → tap **Meaning** | |
| **4. Home-screen shortcut** | Long-press the **अ** app icon → **Look up a word** | |

Other options in Settings: draw an **L** from the screen edge, or the floating **अ bubble**. In the card, 🎤 = say a word in English, long-press 🎤 = Hindi.

You can type in English, Hindi (हिंदी), or Hinglish ("jugaad", "kya matlab hai gaslighting"). Spelling mistakes are fixed for you. Every word you look up is saved on the phone, so it opens instantly and offline the next time. Tap 🔊 to hear the pronunciation.

---

## 1. Get a free Gemini API key (2 minutes, once)

Arth uses **Google Gemini** by default, with a free key:

1. Open **aistudio.google.com/apikey** and sign in with your Google account.
2. Tap **Create API key** and copy it (it starts with `AIza`). No card needed.
3. In Arth, choose **Gemini (free)**, paste the key, and tap **Save**.

Good to know about the free plan:
- Google sets per-minute and per-day limits; you can see yours in AI Studio. The daily count resets at midnight US Pacific time (early afternoon in India). Words you've looked up before are saved on the phone and don't count.
- On the free plan, Google may use what you send (the words you look up) to improve its products.
- A Google One / Google AI Plus subscription does **not** include API access, so it can't be used here, but you don't need it.
- The default model is `gemini-3.1-flash-lite`. If Google retires it, Arth automatically tries newer free Flash-Lite/Flash models. You can also type another model in Settings.

**Optional, paid:** choose **Claude (paid)** in Arth and paste an Anthropic API key from console.anthropic.com instead. It uses Claude Haiku 5.5, about one paisa per new word.

## 2. Build and install the app

### Option A: Android Studio (if you have a PC/laptop)
1. Unzip this folder and open it in Android Studio (**File → Open**). Let Gradle sync finish.
2. On your phone, turn on **Developer options → USB debugging** and connect it.
3. Press ▶ **Run**. The app installs on your phone.

### Option B: GitHub builds the APK for you (no Android Studio needed)
1. Create a new **private** repository on GitHub and upload everything in this folder, including the hidden `.github` folder.
2. Open the repo's **Actions** tab. The **Build APK** run starts by itself and takes about 3–5 minutes.
3. Open the finished run, download **Arth-apk** under *Artifacts*, unzip it, and open `app-debug.apk` on your phone. Allow "Install unknown apps" for your browser or file manager when Android asks.

> Every build is signed with the same key (`app/arth-debug.keystore`) and gets a higher version number, so a new APK installs **as an update** over the old one and keeps your settings. It's a debug key for personal use; make your own private key if you ever publish the app.

## 3. Set up on the phone (2 minutes)

Open **Arth**:
1. Choose **Gemini (free)**, **paste your key** → *Save*.
2. Under **Open Arth from anywhere**, keep **Shake the phone**, tap **Turn on** → allow *Display over other apps* → come back. Too easy or too hard to trigger? Change **How firm a shake**.
   - Android says **"App was denied access"**? Tap **App info** in Arth → **⋮** (top right) → **Allow restricted settings**, then try again. Android does this for apps installed outside the Play Store.
3. (Optional) **Add the tile** to Quick Settings.

Then test it: play a YouTube video, shake the phone, and say a word.

---

## The volume-key gesture (switched off for now)

The code for a "special gesture" (hold both volume keys, or the accessibility button, to look up the selected word) is in `ArthAccessibilityService.kt`, but it is **turned off**. In India, Google Play Protect blocks installing an app from a browser or file manager if the app declares an accessibility service. To turn it back on:

1. In `AndroidManifest.xml`, move the `ArthAccessibilityService` `<service>` block out of the comment.
2. In `res/layout/activity_main.xml`, delete `android:visibility="gone"` from `@id/gestureSection`.
3. Install it over USB from Android Studio (not blocked), or turn off Play Protect scanning while you install.
4. In Android settings: *Accessibility → Arth volume-key shortcut → shortcut*. If it's greyed out: *App info → ⋮ → Allow restricted settings*.

## Phone-specific tips (Xiaomi / Redmi / POCO / Realme / Oppo / Vivo)

These phones block apps more aggressively than stock Android:
- **Shake (or L, or bubble) does nothing, or a "Tap to look up" notification appears instead?** Go to *App info → Other permissions* and turn on **"Display pop-up windows while running in the background"**. Also check **"Display pop-up window"**.
- **Gesture stops working after a while?** Go to *App info → Battery* and set it to **No restrictions**, and turn on **Autostart**.
- **"Arth" missing in an app's menu?** Some apps (Instagram, some games) hide the text menu. Copy the word and shake instead.
- **Banking/UPI app warns about a "screen overlay"?** Shake mode keeps a 1-pixel invisible window on screen (Android 15+ only lets apps open themselves while they have one). Tap **Turn off** on Arth's notification while you use that app.
- **The L gesture scrolls the page instead?** Many phones (realme/OPPO especially) ignore touches right at the screen edge. Use Shake, or start the L a little further from the edge.

## Privacy

- Your API key stays in the app's private storage on your phone.
- A word is sent to Gemini (or Claude) **only** when you look it up. Nothing else leaves the phone.

## Tuning the gestures

- **Shake:** `ShakeDetector.kt`: the LIGHT/MEDIUM/FIRM thresholds (m/s²) and the half-second window.

In `FloatingService.kt`:
- **Where the invisible L strip is:** `addEdgeStrip()`: 28dp wide, from 16% down the screen, 36% of the screen tall (kept above the keyboard).
- **How strict the L is:** `object LShape` at the bottom: minimum stroke length, allowed wobble, and time limit.
- **Other shapes** (e.g. a "V" or a circle): write another `matches()` and call it from `LGestureListener`.

## Changing how answers look

Everything about the answer style lives in **`Prompt`** inside `app/src/main/java/com/arth/meaning/MeaningClient.kt` (shared by Gemini and Claude). Edit the rules there (for example "meaning under 8 words" or "also give the Marathi meaning"), add the new field to `Meaning.kt` and `activity_lookup.xml`, then rebuild. In the app's **Settings** you can also:
- switch Hindi to **Hinglish** (English letters), and
- change the **model** (defaults: `gemini-3.1-flash-lite`, or `claude-haiku-5-5` for Claude).

## Project map

```
app/src/main/
├── AndroidManifest.xml            entry points: text menu, Web search, share, L gesture, tile, shortcut
├── java/com/arth/meaning/
│   ├── LookupActivity.kt          the floating meaning card
│   ├── MeaningClient.kt           calls Gemini (free) or Claude + the prompt (edit answer style here)
│   ├── Meaning.kt                 result model + on-phone cache / recent words
│   ├── FloatingService.kt         shake / L / bubble: opens Arth from any app
│   ├── ShakeDetector.kt           recognises a deliberate shake
│   ├── ArthAccessibilityService.kt  volume-key gesture (off for now, see above)
│   ├── ArthTileService.kt         Quick Settings tile
│   ├── MainActivity.kt            setup screen
│   ├── Prefs.kt                   settings
│   └── BootReceiver.kt            turns the gesture back on after a restart
└── res/                           layouts, colours (light + dark), icons
```

Built with plain Android and Kotlin: no third-party libraries, minSdk 26 (Android 8.0+), targetSdk 35.
