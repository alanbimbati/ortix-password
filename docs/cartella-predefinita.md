# Cartella predefinita in Ortix (0.7.0)

Regola di Alan del 30/12/2026: «Tutte le app devono avere la cartella di default su Ortix e la possibilità quindi di condividerla con qualcuno/altro device». Per Password: «Anche password deve essere condivisibile».

## Intento

L'archivio cifrato sta di default in `Ortix/Password`, senza cercare cartelle a mano. Da lì si condivide con Ortix. Sull'altro dispositivo, accettata la cartella, Password trova l'archivio da sola. Chi ha già un archivio altrove resta com'è e può portarlo lì con una copia verificata.

## Come

- Password non ha permessi sui file. In `Ortix/Password` legge e scrive con l'accesso che dà Ortix dopo la conferma (`CentroOrtix.accesso`, documenti di `it.ortix.file.cartelle`). La conferma in Ortix non si può saltare.
- «Crea un archivio»: una finestra propone `Ortix/Password`; l'altra scelta è «Scelgo io», la finestra di Android di prima.
- Schermata iniziale: se Ortix ha dato a Password `Ortix/Password`, gli archivi che ci sono compaiono nella lista. Se la cartella è arrivata da un altro dispositivo e non è ancora di Password, lo si propone una volta.
- «Sincronizzazione», archivio altrove: «Porta l'archivio in Ortix/Password». Copia, confronto delle impronte, poi l'archivio si chiude e si riapre dalla lista. L'originale non si tocca.
- Il file chiave non va mai in quella cartella e non si condivide: lo dicono la finestra di creazione e quella della copia. Se nella cartella c'è altro oltre all'archivio, «Sincronizzazione» lo segnala.
- Chi riceve la cartella apre l'archivio solo con la password principale: lo dice la finestra di creazione.
- Crittografia, derivazione della chiave e formato non cambiano.

## Criteri di accettazione

1. Senza Ortix, con Ortix che non risponde o con contratto sotto 2: «Crea un archivio» apre la finestra di Android, come prima.
2. Ortix ha assegnato a Password un'altra cartella: resta com'è; «Crea un archivio» apre la finestra di Android.
3. Con Ortix, nessuna cartella: la finestra propone `Ortix/Password` e nomina il file chiave. Dopo la conferma in Ortix l'archivio nasce lì senza altre scelte. Annullando in Ortix non nasce niente.
4. Se in `Ortix/Password` c'è già un archivio, non se ne crea un secondo: si propone di aprire quello.
5. Un archivio presente in `Ortix/Password` compare nella lista iniziale da solo, una volta.
6. Cartella arrivata da un altro dispositivo e non ancora assegnata: una sola proposta, mai ripetuta dopo un no.
7. Archivio in `Ortix/Password`: «Sincronizzazione» mostra stato, dispositivi e conflitti senza «Scegli cartella»; «Confronta» funziona come nelle altre cartelle.
8. «Porta l'archivio in Ortix/Password»: la copia ha la stessa impronta dell'originale, altrimenti viene tolta e non cambia niente. L'originale resta. Con modifiche non salvate non parte.
9. Dopo la copia la lista mostra l'archivio nuovo e non più il vecchio; il file vecchio è ancora al suo posto.
10. Aggiornando dalla 0.6.0 con un archivio altrove: archivio, cartella scelta e conflitti restano; nessuna finestra nuova all'apertura dell'archivio.
11. Nessun permesso nuovo, nessun `INTERNET`. Nessuna chiamata a Ortix sul thread principale.

## Limiti

- Ortix 0.9.2 avrà `Ortix/Password` come cartella propria di Password. Con un Ortix più vecchio, se la conferma non assegna quella cartella, resta la scelta a mano.
- Password non tiene dati dell'utente in memoria privata: l'archivio è sempre un file scelto dalla persona. Per questo non c'è un trasloco automatico all'aggiornamento.
- L'associazione con il file chiave non passa all'archivio copiato: va scelto di nuovo all'apertura.
