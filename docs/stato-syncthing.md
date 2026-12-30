# Stato di Syncthing (0.6.0, contratto Ortix 2)

## Intento

Password dice se la cartella dove sta l'archivio è condivisa, con chi, se è allineata e se ci sono file di conflitto, chiedendolo a Ortix come le altre app Ortix. Non tocca i file, non unisce niente da sola e non chiede permessi nuovi.

## Come

- Guida comune: `stile-ortix/CONTRATTO-ORTIX-2.md`. Il client è `it/ortix/centro/CentroOrtix.kt`, copia identica di quello di Ortix 0.9.0 (commit `afe35e0b`). Non si modifica qui: una prova ne controlla l'impronta.
- Password usa una cartella sola, scelta nella conferma di Ortix. Stato e dispositivi si mostrano **solo** se l'archivio sta in quella cartella o in una sua sottocartella.
- Titoli, testi e tasti sono quelli comuni della guida.
- I conflitti dell'archivio si cercano come prima nella cartella scelta con Android; in più si elencano quelli che segnala Ortix.

## Criteri di accettazione

1. Senza Ortix l'app va come prima: nessuna finestra nuova all'avvio; nella sezione «Sincronizzazione» il testo comune.
2. Ortix presente che non risponde: testo comune e «Apri Ortix»; la spiegazione di Ortix non si mostra.
3. «Usa la cartella di Ortix» propone la cartella dell'archivio. Nessun file si sposta. Al ritorno lo stato si aggiorna da solo.
4. Archivio fuori dalla cartella assegnata: nessuno stato né dispositivo attribuito all'archivio.
5. Archivio dentro: titolo breve, spiegazione di Ortix, dispositivi; «✓ Sincronizzata» solo con `aggiornata`.
6. Conflitti: «1 conflitto» / «N conflitti» con copia e originale. Nessuna unione o cancellazione automatica.
7. «Condividi», «Smetti di condividere», «Apri Ortix» aprono Ortix; se non si riesce lo si dice.
8. Con la sezione aperta lo stato si segue; un solo osservatore, tolto quando l'app va in secondo piano.
9. Nessuna lettura di Ortix sul thread principale. Nessun permesso nuovo, nessun `INTERNET`.
10. Archivi e impostazioni della 0.5.0 restano dopo l'aggiornamento.

## Limiti

Ortix risponde solo all'APK firmato: la build di debug risulta «non risponde». Se l'archivio è aperto da un servizio che non è la memoria del telefono o una scheda, la cartella non si può riconoscere. Dalla 0.7.0 l'accesso ai file dato da Ortix si usa solo per `Ortix/Password`: vedi [cartella-predefinita.md](cartella-predefinita.md).
