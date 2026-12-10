<p align="center">
  <img src="docs/logo.png" alt="MovieFree logo" width="320">
</p>

# MovieFree for Android TV

[English](#english) · [עברית](#עברית) · [Download / הורדה](https://github.com/Banditor/MovieFree-Android-TV/releases/latest)

## English

MovieFree is an open-source, remote-first app for browsing Cinejoy and watching on **Android TV and Google TV**. It requires Android 12 or later and Android System WebView.

- Browse the catalog with a D-pad cursor. Open Cinejoy directly from the home grid, or resume one of your last ten titles. Favorites are stored on the device.
- Seek ten seconds with Left and Right. Press **CH+ / CH−** to cycle through available Hebrew subtitle files.
- MovieFree selects available Hebrew subtitles at the start of playback and remembers your file choice for each film or episode. It also supports legacy encodings in compatible Hebrew subtitle files.
- Press **INFO / i** to show Cinejoy’s original controls. Use the arrows to move focus and **OK** to select. Hold **OK** when Cinejoy offers to skip the intro or move to the next episode.
- Select **2160p** when available. Compatible Lightspeed streams use Android’s native player.
- Use Settings to refresh the Cinejoy address from the public FMHY directory.

Download the signed APK from [Releases](https://github.com/Banditor/MovieFree-Android-TV/releases/latest) and open it on your TV with a file manager. MovieFree is an independent app. The catalog and available streams come from Cinejoy.

## עברית

<div dir="rtl">

MovieFree היא אפליקציה בקוד פתוח לצפייה ב־Cinejoy ובניווט עם שלט ב־**Android TV וב־Google TV**. נדרשים Android 12 ומעלה ו־Android System WebView.

- אפשר לפתוח את Cinejoy מתוך גריד הבית, לחדש אחת מעשר הצפיות האחרונות ולשמור מועדפים מקומית בטלוויזיה.
- חיצי ימין ושמאל מדלגים עשר שניות, וכפתורי **CH+ / CH−** עוברים בין קובצי הכתוביות הזמינים בעברית.
- בתחילת הניגון האפליקציה בוחרת כתוביות זמינות בעברית, שומרת את בחירת הקובץ לכל סרט או פרק ותומכת בקידודי עברית ישנים בקבצים תואמים.
- לחיצה על **i / INFO** פותחת את סרגל Cinejoy המקורי. החיצים מעבירים מיקוד ו־**OK** מפעיל את הפקד. כשמופיעה הצעה לדלג על פתיח או לעבור לפרק הבא, החזק **OK**.
- אפשר לבחור **2160p** כשהאיכות זמינה. בזרמים תואמים של Lightspeed, האפליקציה משתמשת בנגן המקומי של Android.
- בהגדרות אפשר לרענן את הכתובת של Cinejoy דרך הספרייה הציבורית FMHY.

להתקנה, הורד את ה־APK החתום מעמוד [הגרסאות](https://github.com/Banditor/MovieFree-Android-TV/releases/latest) ופתח אותו באמצעות מנהל קבצים בטלוויזיה. MovieFree היא אפליקציה עצמאית. הקטלוג ומקורות הצפייה מגיעים מ־Cinejoy.

</div>

## Screenshots · תמונות מהאפליקציה

| Home · מסך הבית | Playback · מסך הניגון |
| --- | --- |
| ![MovieFree home screen with fictional recent titles](docs/screenshots/home.png) | ![MovieFree playback controls over the Northern Lights demo clip](docs/screenshots/playback.png) |

These images were rendered offscreen from the MovieFree Android TV views using fictional titles and a synthetic sample clip.

התמונות הופקו מתצוגת האפליקציה בהדגמה מבודדת, עם כותרים בדיוניים וקטע וידאו שנוצר להדגמה.

## Build · בנייה

Use JDK 17 and Android SDK 36. Set the Android SDK through Android Studio, `ANDROID_HOME` or a local `local.properties`.

~~~sh
./gradlew assembleDebug testDebugUnitTest lintDebug
node test/site-contract.mjs
~~~

On Windows, use `gradlew.bat`. The JavaScript tests use a local fixture and a Chromium-based browser. Set `CINEJOY_CHROME` if it is installed in a non-default location. To sign a release yourself, configure `.signing/signing.properties` locally with your signing key. The Gradle file documents the property names.

[MIT license](LICENSE)
