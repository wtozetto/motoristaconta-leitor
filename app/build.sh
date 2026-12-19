set -e
SDK=~/android-sdk
BT=$SDK/build-tools/34.0.0
AJ=$SDK/platforms/android-34/android.jar
APP=~/workspace/motoristaconta-leitor-notificacoes/app
OUT=/tmp/leitor-build
rm -rf $OUT; mkdir -p $OUT/classes $OUT/dex
LIBS=$(ls $APP/libs/*.jar | paste -sd:)
~/kotlinc/bin/kotlinc -classpath "$AJ:$LIBS" -d $OUT/classes $(find $APP/src/main/java -name "*.kt")
$BT/d8 --lib $AJ --min-api 26 --output $OUT/dex $(find $OUT/classes -name "*.class") ~/kotlinc/lib/kotlin-stdlib.jar $APP/libs/*.jar
mkdir -p $OUT/res
$BT/aapt2 compile --dir $APP/src/main/res -o $OUT/res/res.zip
$BT/aapt2 link -o $OUT/app-unsigned.apk -I $AJ -R $OUT/res/res.zip --manifest $APP/src/main/AndroidManifest.xml --min-sdk-version 26 --target-sdk-version 34 --version-code 10 --version-name 1.9
# classes.dex precisa estar na raiz
cd $OUT/dex && zip -q ../app-unsigned.apk classes*.dex
$BT/zipalign -f 4 $OUT/app-unsigned.apk $OUT/app-aligned.apk
if [ ! -f ~/.android/debug.keystore ]; then mkdir -p ~/.android; keytool -genkeypair -keystore ~/.android/debug.keystore -storepass android -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"; fi
$BT/apksigner sign --ks ~/.android/debug.keystore --ks-pass pass:android --key-pass pass:android --out ~/workspace/your_files/motoristaconta-leitor.apk $OUT/app-aligned.apk
$BT/apksigner verify ~/workspace/your_files/motoristaconta-leitor.apk && echo ASSINATURA_OK
$BT/aapt dump badging ~/workspace/your_files/motoristaconta-leitor.apk | head -5
ls -la ~/workspace/your_files/motoristaconta-leitor.apk
