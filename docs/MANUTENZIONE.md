# Manutenzione

JDK 17, SDK 36, Build Tools 36.0.0, NDK 28.2.13676358, CMake 3.22.1. Gradle 8.14.2 tramite wrapper. Variabile ANDROID_HOME impostata sullo SDK. Eseguire nel turno autorizzato del blocco 1, con 10 GiB di RAM disponibili e 50 GiB liberi su disco. Dare precedenza a Wallet.

```sh
JAVA_TOOL_OPTIONS=-XX:ActiveProcessorCount=4 ./gradlew --no-daemon --no-configuration-cache --max-workers=4 -Dorg.gradle.jvmargs="-Xmx3G -XX:ActiveProcessorCount=4" -Pkotlin.compiler.execution.strategy=in-process :database:testDebugUnitTest :app:testLibreDebugUnitTest :app:assembleLibreRelease :app:assembleLibreDebug :app:assembleLibreDebugAndroidTest :database:assembleDebugAndroidTest :crypto:assembleDebugAndroidTest
```

La release è senza firma. Chiave locale in `~/.config/ortix-password/release.p12`. Firmare con apksigner e credenziali lette da file, verificare firma, allineamento e manifest. Non versionare dati di firma. Su AOSP isolato installare la debug e i tre APK di test, eseguire AndroidJUnitRunner per ogni package di test, verificando il nome del dispositivo prima di ogni comando. Confrontare gli archivi fittizi con KeePassXC. Disinstallare solo il pacchetto di prova su questo emulatore prima di provare la firma di distribuzione.

Per gli aggiornamenti vedere [upstream](upstream.md). Ricontrollare in particolare i permessi SAF, la conservazione dei binari nella cronologia, il confronto prima della scrittura, i campi delle passkey e l’esclusione dal backup. Provare aggiornamento e recupero dei dati fittizi con la stessa firma dalla seconda versione. Aggiungere prove su un dispositivo fisico prima di affidare dati reali.

`app/src/main/java/it/ortix/centro/CentroOrtix.kt` è copiato da Ortix: per aggiornarlo si ricopia il file intero e si cambiano l’impronta in `SyncStatusTest` e la versione in `componenti.json`. Lo stato vero si prova solo con l’APK firmato e Ortix installata (arm64: sul telefono di prova, non sull’emulatore x86_64).
