#!/usr/bin/env bash
set -euo pipefail
apk="${1:?Pass the path to the Android APK}"
tools="${ANDROID_HOME:?Set ANDROID_HOME}/build-tools/36.0.0"
"$tools/apksigner" verify --verbose --print-certs "$apk"
info=$("$tools/aapt2" dump badging "$apk")
grep -F "package: name='app.twinwave.next' versionCode='24' versionName='0.18'" <<<"$info"
grep -F "application-label:'Twinwave 0.18'" <<<"$info"
manifest=$("$tools/aapt2" dump xmltree "$apk" --file AndroidManifest.xml)
grep -Fq 'android:localeConfig(' <<<"$manifest"
grep -Fq 'android:roundIcon(' <<<"$manifest"
"$tools/aapt2" dump resources "$apk" | awk '
 /^    resource / { name=$3 }
 name ~ /^string\/tw_/ && /^      \(/ { count[$1]++ }
 END {
   n=count["()"]
   if (!n || n!=count["(hy)"] || n!=count["(ru)"] || n!=count["(uk)"] || n!=count["(kk)"]) exit 1
   print n, "compiled messages per language"
 }'
for value in android.intent.action.VIEW "*.here.now" /twinwave/tap android.intent.action.SEND android.intent.action.SEND_MULTIPLE android.intent.category.DEFAULT '*/*' app.twinwave.MainActivity app.twinwave.TapService app.twinwave.BrowserTapActivity android.intent.category.BROWSABLE app.twinwave.ReceiveActivity app.twinwave.ReplyActivity app.twinwave.AppTapActivity app.twinwave.LegacyAppTapActivity application/vnd.app.twinwave.transfer app.twinwave.QuickReceiveActivity app.twinwave.LegacyQuickReceiveActivity application/vnd.app.twinwave.quickshare android.permission.DISPATCH_NFC_MESSAGE app.twinwave.next.files android.nfc.action.NDEF_DISCOVERED; do
  grep -Fq "\"$value\"" <<<"$manifest"
done
unzip -p "$apk" assets/exchange.html | cmp - "$(dirname "$0")/../android/app/src/main/assets/exchange.html"
echo 'APK version, identity, share filters, NFC service and page verified'
