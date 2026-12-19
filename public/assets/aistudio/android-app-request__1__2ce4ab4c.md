# Request: Native Android App for Downloading Video & Audio (YouTube, TikTok, Facebook, Instagram, X/Twitter and many more)

## 0. Context and constraints (read first)
- I previously had this built as a PWA with a server backend (Next.js + Bun + yt-dlp). It failed because the hosting server's datacenter IP was blocked by YouTube. **Do not use a remote server.** Build a **native Android app** that runs everything **on the device**, so requests come from the user's own phone connection.
- **I only have an Android phone, no computer.** Everything must be buildable and installable from a phone (see section 13).
- My mobile data plan is limited: never download more than needed. When a time segment is selected, fetch only that segment.
- The app UI language is **Arabic by default (full RTL)**, with an English switch (LTR).
- Developer name shown in the app: **Samer Mohamed Zakaria**.

## 1. Tech stack
- **Kotlin + Jetpack Compose + Material 3**, min SDK 24, target the latest stable SDK.
- Run **yt-dlp and ffmpeg on-device** using the **youtubedl-android** library (by yausername) and its ffmpeg module, which bundle yt-dlp, Python and ffmpeg inside the APK. Verify the latest maintained version and its setup. If a better maintained alternative exists, tell me why and use it.
- Background downloads via **foreground service / WorkManager** with a progress notification (progress %, speed, cancel button).
- Save files with **MediaStore** (scoped storage): videos to Movies, audio to Music. No broad storage permissions.
- Local history using Room (title, platform, thumbnail, file path, date).
- Hilt or simple manual DI, Kotlin Coroutines/Flow, clean architecture (UI / domain / data).

## 2. Splash screen
- Show a splash screen at launch with the developer name **Samer Mohamed Zakaria** in a 3D animated style.
- It disappears **automatically after 2–3 seconds**, with **no button** and no interaction, then opens the main screen.
- Use the Android 12+ SplashScreen API for the system splash, plus a custom animated Compose splash for the name.

## 3. Design
- **3D look on everything**: buttons, cards, lists, switches, bottom sheets. Use layered shadows, gradients, highlights, slight perspective rotation (graphicsLayer), and a physical "press down" animation on buttons.
- **Light mode (default) and Dark mode**, switchable from Settings. Remember the choice.
- **Rare, unconventional colors** that apps rarely use. Propose a distinctive palette for both modes and justify it briefly.
- Full RTL support for Arabic; layout mirrors correctly in English (LTR).
- Put all strings in resource files (`values/` and `values-ar/`), no hardcoded text. Use per-app language (LocaleManager / `AppCompatDelegate.setApplicationLocales`) so the language switch works without changing the phone's system language.

**Design emphasis (mandatory):**
- Colors must be BOLD, saturated and unusual, not muted or pastel. Avoid typical app colors (standard blue, red, green, purple gradients). Use a striking, memorable palette (for example vivid chartreuse, hot coral-orange, electric teal, deep magenta, saturated amber) with strong contrast and good text readability in both Light and Dark modes. Show me the final palette with hex codes.
- 3D must be real and visible, not just a drop shadow: buttons look like thick physical keys with a top face, a visible side/depth edge, highlights and inner shadows, and they visibly sink when pressed. Cards float with layered shadows and a slight tilt that reacts to touch or device motion. Switches, sliders, chips and the bottom sheet follow the same 3D style. The thumbnail card and the splash screen name must also have depth.
- Keep animations smooth (60fps) and make sure the 3D style does not hurt readability or performance on mid-range phones.

## 4. Supported platforms and links
The app must work with links from **any site that yt-dlp can extract**, not only a fixed list.

**Main platforms (show their icon and name after detection):**
- YouTube (videos, Shorts, live replays)
- TikTok
- Facebook (videos, Reels, Watch)
- Instagram (Reels, posts, IGTV)
- **X (Twitter)** (videos and GIFs inside posts)

**Other global platforms to support and test (verify each against the current yt-dlp supported-sites list and tell me which ones currently work):**
- Reddit, Vimeo, Dailymotion, Twitch (clips and past broadcasts), Pinterest, Snapchat (public Spotlight), LinkedIn, Threads, Likee, Bilibili, VK, Rumble, SoundCloud (audio), Telegram public posts, and any other popular platform yt-dlp supports.

**Any other website that offers a share link:**
- When the user pastes or shares a link from a site that is not in the list above, do not reject it. Try yt-dlp's normal extractors first, then the generic extractor, and show the platform as "Other site" with the domain name.
- If extraction fails, show a clear message explaining why (unsupported site, private content, login required, DRM-protected content, or blocked) instead of a generic error.
- **DRM-protected content** (such as paid streaming services) cannot be downloaded. Detect it when possible and tell the user clearly.
- Auto-detect the platform from the link, and do not require the user to choose a platform manually.
- Build the platform detection so that adding a new site later does not require changing the download logic.

## 5. Main screen (inside the app)
- Link input field with a paste button. Auto-detect the platform and show its icon.
- After a link is entered, fetch video info using yt-dlp (`--dump-json`): title, thumbnail, duration, available formats.
- Show the **title and thumbnail** of the video.
- **Video download**: choose resolution from the real available list (e.g., 1080p, 720p, 480p, 360p...) and show the **estimated file size next to each option** (use `filesize` / `filesize_approx`, or estimate from bitrate × duration when missing, and mark estimates with "≈").
- **Audio download**: choose from **many formats** with sizes: MP3 (128/192/320 kbps), M4A (AAC), OPUS, OGG, WAV, FLAC. Show the estimated size for each.
- **Video duration and segment selection (fast and precise control, mandatory)**: the user must be able to pick exactly "from this moment to that moment" and download **only that part** of the video or audio (or the full item).
  - As soon as the video info loads, show the **total duration prominently**, both as HH:MM:SS and as total seconds (for example "1:12:30 = 4350 seconds").
  - A timeline **range slider with a start handle and an end handle**. Handles snap to whole seconds, with an option for finer precision if the platform allows accurate cuts.
  - **Fast control for each handle**: buttons for -1s / +1s and -10s / +10s; holding a button repeats quickly; tapping the time lets the user **type the exact value** (HH:MM:SS, MM:SS, or plain seconds); two fields clearly labeled "From" and "To".
  - **Quick helpers**: "Set start here" and "Set end here" while previewing, and presets such as first 10 seconds, first 30 seconds, first minute, last minute.
  - **Zoomable timeline** so that on very long videos (for example 2 hours) the user can still choose a precise second easily.
  - Show small **preview frames** at the start and end positions when the platform provides lightweight thumbnails or storyboards, without downloading extra video data (my data plan is limited).
  - **Validation**: the end must be after the start and both must be inside the video duration. Show clear messages if not.
  - Always show the **selected length** (for example "Selected: 00:45") and the **updated estimated file size** live as the handles move.
  - The Download button then downloads only the chosen range, for both video and audio.
- Download button, progress, cancel, and open/share the finished file.

## 6. Share-sheet mini window (very important)
When the user taps **Share** inside any app (YouTube, TikTok, Facebook, Instagram, X, a browser, or any other app), my app must appear in the Android share list. Selecting it must **NOT switch to the full app**. Instead, a **small overlay window (bottom sheet)** appears on top of the current app.

Implementation requirements:
- Intent filter for `ACTION_SEND` with `text/plain`, handled by a **separate lightweight Activity with a transparent/dialog theme** (translucent window, `excludeFromRecents`, `taskAffinity=""`, and a `launchMode` chosen so it doesn't pull the main app forward). Show a **Material 3 modal bottom sheet** inside it. Tapping outside or pressing back closes it.
- Extract the URL from `EXTRA_TEXT` (the shared text may contain extra words around the link; parse the URL robustly). Also handle `ACTION_VIEW` links if useful.
- The sheet shows:
  1. **Video thumbnail (cover image)** and **video title** (with a loading skeleton while info is fetched), plus the platform name.
  2. Two sections or tabs: **Audio** and **Video**.
  3. **Audio options**: many format/quality choices (MP3 128/192/320, M4A, OPUS, OGG, WAV, FLAC), each with its estimated size.
  4. **Video options**: resolution choices (1080p, 720p, 480p, 360p...), each with its estimated size.
  5. The **video duration** shown clearly, and a compact **"Download a segment only"** toggle that reveals a small but fast start/end control: "From" and "To" fields (HH:MM:SS or seconds), -1s/+1s and -10s/+10s buttons, a compact range slider, the selected length, and the updated estimated size. The same segment logic as the main screen applies.
  6. A **Cancel** button that closes the sheet and cancels any ongoing action.
- Tapping an option **starts the download in the background** (foreground service + notification), closes the sheet, and returns the user to the app they were in. Show a short toast/snackbar "Download started".
- The same 3D design, theme and language as the main app.
- Handle errors inside the sheet clearly (invalid link, unsupported site, private/deleted video, no internet, blocked by platform).

## 7. Cookies / login (optional, for private or restricted content)
- Provide an optional **"Sign in" screen using an in-app WebView** (Facebook / Instagram / YouTube / X). After the user logs in, capture the cookies with `CookieManager`, convert them to **Netscape cookies.txt format**, and pass them to yt-dlp (`--cookies`).
- Store cookies **encrypted** (EncryptedSharedPreferences / Keystore), allow deleting them anytime, and never send them anywhere except to the platform through yt-dlp.
- Also allow pasting cookies manually as a fallback.
- Explain simply in the UI when cookies are needed (private accounts or "login required" errors).

## 8. Settings screen
- Light/Dark mode toggle.
- Language switch: Arabic / English.
- Default download behavior and default quality (optional).
- Manage saved cookies.
- **"Update downloader engine"** button that updates yt-dlp inside the app (youtubedl-android supports updating), plus an optional automatic periodic update (only on Wi-Fi if I choose that). Explain that updates matter because platforms change often.
- **"Contact us" button** that opens WhatsApp for the Sudanese number **0906610859**. Use the international format by dropping the leading 0 and adding Sudan's country code: `https://wa.me/249906610859`. Fall back to the browser if WhatsApp isn't installed.
- About section with the developer name Samer Mohamed Zakaria.

## 9. Download and trimming logic (explain and implement)
- **Full video**: format selection like `bestvideo[height<=H]+bestaudio/best[height<=H]`, merged by ffmpeg into MP4.
- **Segment**: use `--download-sections "*START-END"` so only that part is fetched, with `--force-keyframes-at-cuts` when accurate cuts are needed. Explain when stream copy (`-c copy`) is possible and when re-encoding is required, and choose the best default.
- **Audio only**: `-x --audio-format <mp3|m4a|opus|vorbis|wav|flac> --audio-quality <bitrate>`, with segment support.
- Platform notes: TikTok, Facebook, Instagram and X may need extra headers, a user agent, or cookies. Handle rate limiting and temporary blocks with retries and clear messages.
- Queue multiple downloads, clean temporary files, and handle cancellation safely.

## 10. Permissions and Android details
- `INTERNET`, `POST_NOTIFICATIONS` (request at runtime on Android 13+), a foreground service with the correct type (`dataSync`), and nothing else unless needed.
- Support Android 7.0 to the latest version; handle Android 13/14/15 foreground-service and notification rules.
- ProGuard/R8 configuration that does not break yt-dlp/ffmpeg; use ABI splits or choose `arm64-v8a` (+ `armeabi-v7a`) to keep the APK size reasonable, and tell me the expected size.

## 11. Quality and legal notes
- Add a short in-app notice that users must respect each platform's terms and copyright law and only download content they have the right to use.
- Clear, friendly error messages in Arabic and English for every failure case.

## 12. App identity
- App name: choose a short name suitable in Arabic and English and tell me what you picked.
- Generate an adaptive launcher icon in the same 3D style and bold color palette.

## 13. How I will build it (phone only, no computer)
I have **no computer**, so provide:
1. The **complete project** (every file, full code, not snippets), organized by folders so I can create it from my phone or upload it to GitHub.
2. A **GitHub Actions workflow** (`.github/workflows/build.yml`) that builds the **APK in the cloud** and publishes it as a downloadable artifact, including how to create the signing key or use a debug-signed APK for personal use.
3. **Step-by-step instructions I can do entirely from my phone**: create a GitHub account, upload the project, run the workflow, download the APK, allow install from unknown sources, and install it.
4. A short **testing checklist** (links from YouTube, TikTok, Facebook, Instagram and X via the share sheet, an "other site" link, segment download, audio formats, language and theme switch).

## 14. What I need in your response
- A complete, working solution covering **everything above**, not only the main parts: splash, design, supported platforms, share mini window, main screen, cookies login, settings, WhatsApp button, trimming, audio formats, sizes, history, notifications, update mechanism, and the cloud build.
- If something is not possible exactly as described on Android (for example a share-sheet overlay limitation on some phones, or a site that yt-dlp cannot extract), tell me clearly and give the closest working alternative, instead of silently skipping it.
- Before finishing, review the whole project for compile errors, missing imports, manifest mistakes and permission problems.
