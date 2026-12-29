# Stato di Syncthing (0.5.0)

## Intento

Password dice se la cartella dove sta l'archivio è condivisa, con chi, se è allineata e se ci sono file di conflitto, chiedendolo a Ortix come le altre app Ortix. Non tocca i file, non unisce niente da sola e non chiede permessi nuovi.

## Come

- Il client è `it/ortix/centro/CentroOrtix.kt`, copia identica di quello di Ortix 0.8.1 (`client/`, commit `3f46eaea`). Non si modifica qui: una prova ne controlla l'impronta.
- Ortix conosce una sola cartella per app. Password mostra stato e dispositivi **solo** se l'archivio sta in quella cartella o in una sua sottocartella.
- I conflitti dell'archivio si cercano come prima nella cartella scelta con Android; se non è stata scelta, si usano quelli segnalati da Ortix.

## Criteri di accettazione

1. Senza Ortix l'app funziona come prima e spiega come condividere la cartella.
2. Ortix presente ma che non risponde: lo dice, senza inventare stati.
3. Nessuna cartella assegnata: un tasto apre la conferma in Ortix proponendo la cartella dell'archivio. Nessun file si sposta.
4. Archivio fuori dalla cartella assegnata: nessuno stato né dispositivo attribuito all'archivio.
5. Archivio dentro: frase di Ortix (stesse parole delle altre app), dispositivi con il loro stato; «Aggiornata» solo se lo dice Ortix.
6. File di conflitto dell'archivio: avviso chiaro, anche senza la cartella scelta con Android. Nessuna unione automatica.
7. Un tocco apre Ortix.
8. Nessun permesso nuovo, in particolare nessun `INTERNET`.
9. Archivi e impostazioni della 0.4.1 restano dopo l'aggiornamento.

## Limiti

Ortix risponde solo all'APK firmato: la build di debug risulta non riconosciuta. Se l'archivio è aperto da un servizio che non è la memoria del telefono o una scheda, la cartella non si può riconoscere.
