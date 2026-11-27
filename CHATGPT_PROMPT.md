# Prompt to paste into ChatGPT (attach LumioGallery.zip with it)

You are my Android build engineer. I attached `LumioGallery.zip`, a complete Android Studio project (Kotlin, Jetpack Compose, Gradle Kotlin DSL) written by another AI. It has NOT been compiled yet, so small build errors are possible.

Your job: get a working debug APK for me through GitHub.

Steps:
1. Unzip and inspect the project. Do NOT redesign it, do NOT remove features, do NOT change the package name `com.lumio.gallery`.
2. Create a NEW PRIVATE GitHub repository named `lumio-gallery` and commit ALL files, keeping the exact folder structure. Do not forget the hidden folder `.github/workflows/build.yml` and the `.gitignore`.
3. The workflow `Build APK` runs on every push (and manually). Run it and wait for the result.
4. If the build fails: read the log, fix ONLY the compile errors with minimal changes (imports, typos, API/version issues), commit, and re-run. Repeat until it succeeds. Do not upgrade the architecture or rewrite screens.
5. When it succeeds, give me:
   - the link to the workflow run and the downloadable artifact `LumioGallery-debug-apk`
   - (if possible) a GitHub Release with the APK attached, so I can download it directly on my phone
   - a short list of every file you changed and why
6. If you cannot access GitHub from here, give me exact step-by-step instructions (Android phone friendly) to create the repo, upload the files, and download the APK from Actions.

Rules:
- Talk to me in Kuwaiti Arabic dialect with emojis.
- Keep the code exactly as it is unless a build error forces a fix.
- At the end, send me the final changed code for any file you modified so I can bring it back to Claude for the next phase.
