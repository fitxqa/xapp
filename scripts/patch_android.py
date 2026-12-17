"""Adds Xapp's permissions, background service, receivers, Firebase libraries, version and signing to the generated Android project."""
import re
M = "android/app/src/main/AndroidManifest.xml"
m = open(M).read()
perms = ["REQUEST_INSTALL_PACKAGES", "READ_PHONE_STATE", "TURN_SCREEN_ON", "CAMERA", "RECORD_AUDIO", "MODIFY_AUDIO_SETTINGS", "POST_NOTIFICATIONS", "FOREGROUND_SERVICE",
         "FOREGROUND_SERVICE_SPECIAL_USE", "FOREGROUND_SERVICE_MICROPHONE", "FOREGROUND_SERVICE_MEDIA_PROJECTION", "RECEIVE_BOOT_COMPLETED", "WAKE_LOCK",
         "USE_FULL_SCREEN_INTENT", "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS", "VIBRATE", "BLUETOOTH_CONNECT", "ACCESS_COARSE_LOCATION", "ACCESS_FINE_LOCATION", "SCHEDULE_EXACT_ALARM", "ACCESS_NETWORK_STATE"]
extra = "".join(f'    <uses-permission android:name="android.permission.{p}" />\n' for p in perms if f"permission.{p}\"" not in m)
extra += '    <uses-permission android:name="android.permission.BLUETOOTH" android:maxSdkVersion="30" />\n'
extra += '    <uses-feature android:name="android.hardware.camera" android:required="false" />\n'
extra += '    <uses-feature android:name="android.hardware.microphone" android:required="false" />\n'
extra += '    <uses-feature android:name="android.hardware.location.gps" android:required="false" />\n'
m = m.replace("</manifest>", extra + "</manifest>")
app_parts = '''
        <service android:name=".CallService" android:exported="false" android:foregroundServiceType="specialUse|microphone">
            <property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"
                android:value="Keeps a private calling app connected so incoming calls can ring" />
        </service>
        <service android:name=".ScreenCaptureService" android:exported="false" android:foregroundServiceType="mediaProjection" />
        <service android:name=".XappControlService" android:exported="true" android:label="Xapp remote help"
            android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE">
            <intent-filter><action android:name="android.accessibilityservice.AccessibilityService" /></intent-filter>
            <meta-data android:name="android.accessibilityservice" android:resource="@xml/xapp_control" />
        </service>
        <service android:name=".XappMessagingService" android:exported="false">
            <intent-filter><action android:name="com.google.firebase.MESSAGING_EVENT" /></intent-filter>
        </service>
        <meta-data android:name="com.google.firebase.messaging.default_notification_channel_id" android:value="xapp_messages" />
        <receiver android:name=".HangupReceiver" android:exported="false" />
        <receiver android:name=".WatchdogReceiver" android:exported="false" />
        <receiver android:name=".TestRingReceiver" android:exported="false" />
        <receiver android:name=".BootReceiver" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.BOOT_COMPLETED" />
                <action android:name="android.intent.action.MY_PACKAGE_REPLACED" />
            </intent-filter>
        </receiver>
    </application>'''
m = m.replace("</application>", app_parts.lstrip("\n"), 1)
# activity: portrait, show over lock screen, xapp:// links from the call notification
m = m.replace('android:name=".MainActivity"', 'android:name=".MainActivity"\n            android:screenOrientation="portrait"\n            android:windowSoftInputMode="adjustResize|stateHidden"\n            android:showWhenLocked="true"\n            android:turnScreenOn="true"\n            android:supportsPictureInPicture="true"\n            android:resizeableActivity="true"', 1)
m = re.sub(r'(<category android:name="android.intent.category.LAUNCHER" />\s*</intent-filter>)', r'''\1
            <intent-filter>
                <action android:name="android.intent.action.VIEW" />
                <category android:name="android.intent.category.DEFAULT" />
                <data android:scheme="xapp" />
            </intent-filter>
            <intent-filter>
                <action android:name="android.intent.action.SEND" />
                <category android:name="android.intent.category.DEFAULT" />
                <data android:mimeType="image/*" />
                <data android:mimeType="video/*" />
                <data android:mimeType="text/plain" />
            </intent-filter>
            <intent-filter>
                <action android:name="android.intent.action.SEND_MULTIPLE" />
                <category android:name="android.intent.category.DEFAULT" />
                <data android:mimeType="image/*" />
                <data android:mimeType="video/*" />
            </intent-filter>''', m, count=1)
open(M, "w").write(m)

G = "android/app/build.gradle"
g = open(G).read()
g += '''

// ---- Xapp: background ringing (native Firebase), version from the build number, signed with the Xapp key ----
dependencies {
    implementation platform("com.google.firebase:firebase-bom:35.1.0")
    implementation "com.google.firebase:firebase-auth"
    implementation "com.google.firebase:firebase-firestore"
    implementation "com.google.firebase:firebase-messaging"
    implementation "com.google.android.gms:play-services-location:21.3.0"
}
android {
    defaultConfig {
        versionCode Integer.parseInt(System.getenv("GITHUB_RUN_NUMBER") ?: "1")
        versionName "1.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
    }
    signingConfigs {
        xapp {
            storeFile file(System.getenv("XAPP_KEYSTORE") ?: "none.keystore")
            storePassword System.getenv("XAPP_KEYSTORE_PASSWORD") ?: ""
            keyAlias "xapp"
            keyPassword System.getenv("XAPP_KEYSTORE_PASSWORD") ?: ""
        }
    }
    buildTypes {
        release {
            if (System.getenv("XAPP_KEYSTORE")) { signingConfig signingConfigs.xapp }
        }
    }
}
'''
open(G, "w").write(g)
print("manifest + gradle patched;", m.count("uses-permission"), "permissions")

# ---- one splash, symbol only (like WhatsApp): system splash colours match the in-app start screen ----
import os
res="android/app/src/main/res"
for folder,col in (("values","#FFFFFF"),("values-night","#0B0B0C")):
    os.makedirs(f"{res}/{folder}",exist_ok=True)
    open(f"{res}/{folder}/xapp_splash.xml","w").write(f'<?xml version="1.0" encoding="utf-8"?>\n<resources><color name="xapp_splash_bg">{col}</color></resources>\n')
st=f"{res}/values/styles.xml"; t=open(st).read()
import shutil
os.makedirs(f"{res}/drawable-nodpi",exist_ok=True)
shutil.copy("assets/splash-system-icon.png", f"{res}/drawable-nodpi/xapp_splash_icon.png")
t=t.replace('<item name="android:background">@drawable/splash</item>','<item name="android:background">@drawable/splash</item>\n        <item name="windowSplashScreenBackground">@color/xapp_splash_bg</item>\n        <item name="android:windowBackground">@color/xapp_splash_bg</item>\n        <item name="windowSplashScreenAnimatedIcon">@drawable/xapp_splash_icon</item>\n        <item name="postSplashScreenTheme">@style/AppTheme.NoActionBar</item>')
open(st,"w").write(t)
print("splash theme patched")


# ---- Firebase settings as Android resources, so Google push works even when Xapp was fully closed ----
import os, json as _json
_cfg = open("www/config.js").read()
def _v(k):
    mm = re.search(k + r'\s*:\s*"([^"]*)"', _cfg); return mm.group(1) if mm else ""
_app_id = _v("androidAppId") or _v("appId")
_vals = {"google_app_id": _app_id, "gcm_defaultSenderId": _v("messagingSenderId"), "google_api_key": _v("apiKey"),
         "google_crash_reporting_api_key": _v("apiKey"), "project_id": _v("projectId"), "google_storage_bucket": _v("storageBucket")}
os.makedirs("android/app/src/main/res/values", exist_ok=True)
open("android/app/src/main/res/values/xapp_firebase.xml", "w").write(
    '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n' +
    "".join(f'    <string name="{k}" translatable="false">{v}</string>\n' for k, v in _vals.items() if v) + '</resources>\n')
print("Firebase resources:", ", ".join(k for k, v in _vals.items() if v), "| Android app id:" , "yes" if _v("androidAppId") else "no (web id)")


# ---- in-app update: FileProvider must be able to share the downloaded APK ----
import os
fp = "android/app/src/main/res/xml/file_paths.xml"
if os.path.exists(fp):
    x = open(fp).read()
    if "xapp_updates" not in x:
        x = x.replace("</paths>", '    <external-files-path name="xapp_updates" path="updates/" />\n</paths>')
        open(fp, "w").write(x)
    print("file_paths: updates folder shared")
else:
    os.makedirs(os.path.dirname(fp), exist_ok=True)
    open(fp, "w").write('<?xml version="1.0" encoding="utf-8"?>\n<paths xmlns:android="http://schemas.android.com/apk/res/android">\n    <external-path name="my_images" path="." />\n    <cache-path name="my_cache_images" path="." />\n    <external-files-path name="xapp_updates" path="updates/" />\n</paths>\n')
    print("file_paths: created")


# remote help (accessibility service) settings + its description shown in Android Settings → Accessibility
import os
os.makedirs("android/app/src/main/res/xml", exist_ok=True)
open("android/app/src/main/res/xml/xapp_control.xml", "w").write("""<?xml version="1.0" encoding="utf-8"?>
<accessibility-service xmlns:android="http://schemas.android.com/apk/res/android"
    android:description="@string/xapp_control_desc"
    android:summary="@string/xapp_control_desc"
    android:accessibilityEventTypes="typeWindowStateChanged"
    android:accessibilityFeedbackType="feedbackGeneric"
    android:canPerformGestures="true"
    android:canRetrieveWindowContent="true"
    android:notificationTimeout="100" />
""")
open("android/app/src/main/res/values/xapp_control.xml", "w").write("""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="xapp_control_desc">Lets a contact help you during an Xapp call. It works only while you share your screen in a call and only after you tap Allow. An orange frame shows while someone is helping, and Stop ends it at any time.</string>
</resources>
""")
print("remote help service added")
