#!/bin/bash
# Build manual com dependências COMPLETAS (AARs + transitivas + recursos +
# manifesto mesclado no AndroidManifest.xml do app).
#
# Histórico: até a v1.9 as libs eram JARs vendorizados sem as transitivas
# AndroidX (core/fragment/activity/loader/lifecycle...), e o Drive quebrava
# no aparelho com "Failed resolution of: Landroidx/...". Agora baixamos os
# AARs oficiais e mesclamos classes + res + R de todas elas.
# (Também há build Gradle na raiz do projeto, com as mesmas dependências.)
set -e
export JAVA_HOME=${JAVA_HOME:-~/jdk17}
export PATH=$JAVA_HOME/bin:$PATH
SDK=~/android-sdk
BT=$SDK/build-tools/34.0.0
AJ=$SDK/platforms/android-34/android.jar
APP=~/workspace/motoristaconta-leitor-notificacoes/app
DEPS=$APP/.deps
OUT=/tmp/leitor-build
VERSION_CODE=13
VERSION_NAME=1.12

# group:artifact:version (raízes + transitivas resolvidas dos POMs)
DEPS_LIST="
androidx.credentials:credentials:1.3.0
androidx.credentials:credentials-play-services-auth:1.3.0
com.google.android.libraries.identity.googleid:googleid:1.1.1
com.google.android.gms:play-services-auth:21.3.0
com.google.android.gms:play-services-auth-base:18.0.10
com.google.android.gms:play-services-auth-api-phone:18.0.2
com.google.android.gms:play-services-base:18.5.0
com.google.android.gms:play-services-basement:18.4.0
com.google.android.gms:play-services-tasks:18.2.0
com.google.android.gms:play-services-fido:21.0.0
androidx.fragment:fragment:1.5.7
androidx.activity:activity:1.5.1
androidx.core:core:1.8.0
androidx.core:core-ktx:1.8.0
androidx.loader:loader:1.1.0
androidx.lifecycle:lifecycle-runtime:2.5.1
androidx.lifecycle:lifecycle-common:2.5.1
androidx.lifecycle:lifecycle-viewmodel:2.5.1
androidx.lifecycle:lifecycle-viewmodel-savedstate:2.5.1
androidx.lifecycle:lifecycle-livedata:2.5.1
androidx.lifecycle:lifecycle-livedata-core:2.5.1
androidx.savedstate:savedstate:1.2.0
androidx.collection:collection:1.1.0
androidx.annotation:annotation:1.5.0
androidx.annotation:annotation-experimental:1.3.0
androidx.concurrent:concurrent-futures:1.1.0
androidx.versionedparcelable:versionedparcelable:1.1.1
androidx.customview:customview:1.1.0
androidx.viewpager:viewpager:1.0.0
androidx.tracing:tracing:1.0.0
androidx.arch.core:core-common:2.1.0
androidx.arch.core:core-runtime:2.1.0
com.google.guava:listenablefuture:1.0
org.jetbrains:annotations:13.0
org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3
org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3
org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.7.3
org.jetbrains.kotlinx:atomicfu-jvm:0.20.2
"

mkdir -p $DEPS/aars $DEPS/extract
for coord in $DEPS_LIST; do
  IFS=: read g a v <<< "$coord"
  if [ ! -f $DEPS/aars/$a-$v.aar ] && [ ! -f $DEPS/aars/$a-$v.jar ]; then
    p="${g//.//}/$a/$v/$a-$v"
    curl -sfL --max-time 60 -o $DEPS/aars/$a-$v.aar "https://dl.google.com/dl/android/maven2/$p.aar" \
      || curl -sfL --max-time 60 -o $DEPS/aars/$a-$v.aar "https://repo.maven.apache.org/maven2/$p.aar" \
      || { rm -f $DEPS/aars/$a-$v.aar; curl -sfL --max-time 60 -o $DEPS/aars/$a-$v.jar "https://dl.google.com/dl/android/maven2/$p.jar" \
      || curl -sfL --max-time 60 -o $DEPS/aars/$a-$v.jar "https://repo.maven.apache.org/maven2/$p.jar"; }
    echo "baixado $a-$v"
  fi
  if [ -f $DEPS/aars/$a-$v.aar ] && [ ! -d $DEPS/extract/$a-$v ]; then
    mkdir -p $DEPS/extract/$a-$v
    unzip -oq $DEPS/aars/$a-$v.aar -d $DEPS/extract/$a-$v
  fi
done

rm -rf $OUT; mkdir -p $OUT/classes $OUT/dex $OUT/res $OUT/gen
JARS=$(ls $DEPS/aars/*.jar $DEPS/extract/*/classes.jar 2>/dev/null | paste -sd:)
~/kotlinc/bin/kotlinc -classpath "$AJ:$JARS" -d $OUT/classes $(find $APP/src/main/java -name "*.kt")

# Recursos: app + todas as bibliotecas, com pacotes extras para gerar os R
$BT/aapt2 compile --dir $APP/src/main/res -o $OUT/res/app.zip
RES_ZIPS="-R $OUT/res/app.zip"
PACKAGES=""
for d in $DEPS/extract/*/; do
  if [ -d $d/res ]; then
    n=$(basename $d)
    $BT/aapt2 compile --dir $d/res -o $OUT/res/$n.zip
    RES_ZIPS="$RES_ZIPS -R $OUT/res/$n.zip"
  fi
  pkg=$(grep -o 'package="[^"]*"' $d/AndroidManifest.xml 2>/dev/null | head -1 | cut -d'"' -f2)
  [ -n "$pkg" ] && PACKAGES="$PACKAGES:$pkg"
done
PACKAGES=${PACKAGES#:}
$BT/aapt2 link -o $OUT/app-unsigned.apk -I $AJ $RES_ZIPS \
  --manifest $APP/src/main/AndroidManifest.xml \
  --min-sdk-version 26 --target-sdk-version 34 \
  --version-code $VERSION_CODE --version-name $VERSION_NAME \
  --extra-packages "$PACKAGES" --java $OUT/gen --auto-add-overlay

# R.java de todos os pacotes
javac -cp $AJ -d $OUT/classes $(find $OUT/gen -name "*.java")

$BT/d8 --lib $AJ --min-api 26 --output $OUT/dex \
  $(find $OUT/classes -name "*.class") ~/kotlinc/lib/kotlin-stdlib.jar \
  $DEPS/aars/*.jar $DEPS/extract/*/classes.jar
cd $OUT/dex && zip -q ../app-unsigned.apk classes*.dex
$BT/zipalign -f 4 $OUT/app-unsigned.apk $OUT/app-aligned.apk
if [ ! -f ~/.android/debug.keystore ]; then mkdir -p ~/.android; keytool -genkeypair -keystore ~/.android/debug.keystore -storepass android -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"; fi
$BT/apksigner sign --ks ~/.android/debug.keystore --ks-pass pass:android --key-pass pass:android --out ~/workspace/your_files/motoristaconta-leitor.apk $OUT/app-aligned.apk
$BT/apksigner verify ~/workspace/your_files/motoristaconta-leitor.apk && echo ASSINATURA_OK
$BT/aapt dump badging ~/workspace/your_files/motoristaconta-leitor.apk | head -5
ls -la ~/workspace/your_files/motoristaconta-leitor.apk
