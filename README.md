# Arth (अर्थ): meaning of any word without leaving your app

An Android app that gives you a short meaning in **simple Indian English and everyday Hindi** right on top of whatever you are reading or watching. You don't have to open Chrome or scroll through long dictionary pages.

For example, if you select **procrastinate**, a card slides up over your app showing:

> **procrastinate** · *verb*
> **Meaning:** To keep delaying work you should do now
> **हिंदी में:** काम को बार-बार टालते रहना
> **Example:** Stop procrastinating, exams are next week!
> **Similar:** delay, put off

## Three ways to open it

| Way | How | Best for |
|---|---|---|
| **1. Select text** | Long-press a word in any app → tap **Meaning** in the menu (sometimes under ⋮) | Reading: Chrome, news, WhatsApp, PDFs |
| **2. Floating bubble** | Tap the small **अ** bubble that floats over every app, then type | YouTube and videos, where you can't select text |
| **3. Quick Settings tile** | Swipe down from the top → tap **Meaning** | When the bubble is off |

You can type in English, Hindi (हिंदी), or Hinglish ("jugaad", "kya matlab hai gaslighting"). Spelling mistakes are fixed for you. Every word you look up is saved on the phone, so it opens instantly and offline the next time. Tap 🔊 to hear the pronunciation.

---

## 1. Get a Claude API key (5 minutes, once)

1. Go to **console.anthropic.com** and sign up.
2. Add a little credit under **Billing**. $5 lasts a very long time: each lookup uses the cheap, fast **Claude Haiku 5.5** model and costs roughly **one paisa**.
3. Under **API keys**, create a key and copy it (it starts with `sk-ant-`).

## 2. Build and install the app

### Option A: Android Studio (if you have a PC/laptop)
1. Unzip this folder and open it in Android Studio (**File → Open**). Let Gradle sync finish.
2. On your phone, turn on **Developer options → USB debugging** and connect it.
3. Press ▶ **Run**. The app installs on your phone.

### Option B: GitHub builds the APK for you (no Android Studio needed)
1. Create a new **private** repository on GitHub and upload everything in this folder, including the hidden `.github` folder.
2. Open the repo's **Actions** tab. The **Build APK** run starts by itself and takes about 3–5 minutes.
3. Open the finished run, download **Arth-apk** under *Artifacts*, unzip it, and open `app-debug.apk` on your phone. Allow "Install unknown apps" for your browser or file manager when Android asks.

> Each cloud build is signed with a new debug key. To install a newer build over an old one, uninstall the old one first.

## 3. Set up on the phone (2 minutes)

Open **Arth**:
1. **Paste your API key** → *Save*.
2. **Turn bubble on** → allow *Display over other apps* → come back.
3. (Optional) **Add the tile** to Quick Settings.

Then test it: open Chrome, long-press any word, and tap **Meaning**.

---

## The volume-key gesture (switched off for now)

The code for a "special gesture" (hold both volume keys, or the accessibility button, to look up the selected word) is in `ArthAccessibilityService.kt`, but it is **turned off**. In India, Google Play Protect blocks installing an app from a browser or file manager if the app declares an accessibility service. To turn it back on:

1. In `AndroidManifest.xml`, move the `ArthAccessibilityService` `<service>` block out of the comment.
2. In `res/layout/activity_main.xml`, delete `android:visibility="gone"` from `@id/gestureSection`.
3. Install it over USB from Android Studio (not blocked), or turn off Play Protect scanning while you install.
4. In Android settings: *Accessibility → Arth gesture → shortcut*. If it's greyed out: *App info → ⋮ → Allow restricted settings*.

## Phone-specific tips (Xiaomi / Redmi / POCO / Realme / Oppo / Vivo)

These phones block apps more aggressively than stock Android:
- **Bubble tap does nothing?** Go to *App info → Other permissions* and turn on **"Display pop-up windows while running in the background"**. Also check **"Display pop-up window"**.
- **Bubble disappears after a while?** Go to *App info → Battery* and set it to **No restrictions**, and turn on **Autostart**.
- **"Meaning" missing in an app's menu?** Some apps (Instagram, some games) hide the text menu. Use the bubble or the gesture there.

## Privacy

- Your API key stays in the app's private storage on your phone.
- A word is sent to Claude **only** when you look it up. Nothing else leaves the phone.

## Changing how answers look

Everything about the answer style lives in **`Prompt`** inside `app/src/main/java/com/arth/meaning/MeaningClient.kt`. Edit the rules there (for example "meaning under 8 words" or "also give the Marathi meaning"), add the new field to `Meaning.kt` and `activity_lookup.xml`, then rebuild. In the app's **Settings** you can also:
- switch Hindi to **Hinglish** (English letters), and
- change the **model** (default `claude-haiku-5-5`).

## Project map

```
app/src/main/
├── AndroidManifest.xml            entry points: text menu, share, bubble, tile (gesture off)
├── java/com/arth/meaning/
│   ├── LookupActivity.kt          the floating meaning card
│   ├── MeaningClient.kt           calls Claude + the prompt (edit answer style here)
│   ├── Meaning.kt                 result model + on-phone cache / recent words
│   ├── BubbleService.kt           the floating अ bubble
│   ├── ArthAccessibilityService.kt  volume-key gesture (off for now, see above)
│   ├── ArthTileService.kt         Quick Settings tile
│   ├── MainActivity.kt            setup screen
│   ├── Prefs.kt                   settings
│   └── BootReceiver.kt            brings the bubble back after restart
└── res/                           layouts, colours (light + dark), icons
```

Built with plain Android and Kotlin: no third-party libraries, minSdk 26 (Android 8.0+), targetSdk 35.
