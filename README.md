<p align="center">
  <img src="docs/logo.png" alt="MovieFree" width="280">
</p>

# MovieFree for Android TV and Google TV

[Download APK · הורדה](https://github.com/Banditor/MovieFree-Android-TV/releases/latest) · [עברית](#עברית) · [English](#english) · [Phone and tablet edition](https://github.com/Banditor/MovieFree-Android)

## English

MovieFree is an independent open-source player for **Android TV and Google TV**. It requires Android 12 or later and an up-to-date Android System WebView. Download the signed APK from [Releases](https://github.com/Banditor/MovieFree-Android-TV/releases/latest) and open it on your device.

- Move the cursor with the D-pad and press **OK** to open a title. Left and Right during playback seek ten seconds.
- On Cinejoy, use **CH+ / CH−** for Hebrew subtitle files, **INFO** for the original toolbar, and hold **OK** when the skip intro or next episode prompt appears.
- When available, choose **2160p**. Compatible Lightspeed streams can use native playback. On FlyStream and Catflix, press **INFO** to use the on-screen cursor for the site's own controls.

The home screen keeps your last ten titles and your favorites locally. On Cinejoy, MovieFree selects the first available Hebrew subtitle file and remembers your choice for each movie or episode.

### Sources and privacy

If Cinejoy is unavailable, MovieFree checks its current address in the public FMHY directory, then tries 7Movies, FlyStream and Catflix when listed and compatible. Settings lets you test individual sources or disable automatic switching. Catflix uses separate episode identifiers, so episodes saved there reopen on Catflix.

MovieFree requests only the Android Internet permission. Compatibility probes use fixed examples. Visited sites and network providers can see your IP address. Opening a title sends the relevant media identifier to the selected source. Playback, subtitles and picture quality depend on the provider.

## עברית

<div dir="rtl">

MovieFree היא אפליקציית צפייה עצמאית בקוד פתוח עבור **Android TV ו־Google TV**. נדרשים Android 12 ומעלה ו־Android System WebView מעודכן. להורדה ולהתקנה פתחו את קובץ ה־APK החתום מעמוד [הגרסאות](https://github.com/Banditor/MovieFree-Android-TV/releases/latest).

- במסך האתר מזיזים את הסמן עם החיצים ופותחים כותר בלחיצה על **OK**. בזמן צפייה חיצי ימין ושמאל מדלגים עשר שניות.
- ב־Cinejoy מחליפים כתוביות בעברית בעזרת **CH+ / CH−**. כפתור **INFO** מציג את סרגל האתר. לחיצה ארוכה על **OK** מפעילה דילוג על פתיח או מעבר לפרק הבא כשההצעה מופיעה.
- כשזמינה איכות **2160p** אפשר לבחור בה. שידורי Lightspeed תואמים יכולים להשתמש בנגן המקומי. ב־FlyStream וב־Catflix לחיצה על **INFO** מאפשרת להשתמש בסמן לבחירת האפשרויות באתר.

במסך הבית נשמרים מקומית עשרת הכותרים האחרונים והמועדפים. ב־Cinejoy האפליקציה בוחרת את קובץ הכתוביות הראשון הזמין בעברית וזוכרת את הבחירה לכל סרט או פרק.

### מקורות ופרטיות

אם Cinejoy אינו זמין, האפליקציה בודקת את הכתובת העדכנית שלו ברשימת FMHY הציבורית. לאחר מכן היא בודקת את 7Movies, את FlyStream ואת Catflix כשהם מופיעים ברשימה ועוברים בדיקת תאימות. בהגדרות אפשר לבדוק כל אחד מהמקורות או לכבות את המעבר האוטומטי. פרקים שנשמרו ב־Catflix נפתחים שוב באותו אתר בגלל שיטת המספור שלו.

האפליקציה מבקשת הרשאת אינטרנט בלבד. בדיקות התאימות משתמשות בדוגמאות קבועות. אתרים וספקי רשת יכולים לראות את כתובת ה־IP של החיבור. בפתיחת כותר נשלח המזהה שלו למקור הנבחר. זמינות התוכן, הכתוביות ואיכות התמונה תלויה בספק.

</div>

## Screenshots · תמונות מהאפליקציה

| Home · מסך הבית | Playback · מסך הניגון |
| --- | --- |
| ![TV home screen with sample titles](docs/screenshots/home.png) | ![TV playback controls over a synthetic aurora](docs/screenshots/playback.png) |

Rendered offscreen using fictional titles. התמונות הופקו בהדגמה מבודדת עם כותרים בדיוניים.

## Build · בנייה

Use JDK 17 and Android SDK 36. Set `ANDROID_HOME` or use a local `local.properties` file.

~~~sh
./gradlew assembleTvDebug testTvDebugUnitTest lintTvDebug
node test/site-contract.mjs
~~~

On Windows use `gradlew.bat`. Browser tests use local fixtures and Chromium. Set `CINEJOY_CHROME` to your browser executable if needed. To sign your own build, provide a private `.signing/signing.properties` using the names in `app/build.gradle`. Run `./gradlew assembleTvRelease` and check the signed APK with `test/verify-release.ps1` in PowerShell.

[MIT license](LICENSE)
