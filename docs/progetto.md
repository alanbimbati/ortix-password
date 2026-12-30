# Ortix Password 0.2.0

Incarico locale `task_b3bd966bc010`, branch `task_b3bd966bc010-ortix-password-0.1.0`, base [KeePassDX Libre 4.6.3](upstream.md). La 0.2.0 (incarico `task_e8fbe3d58839`, branch `78-confronto-riga-per-riga`) aggiunge il confronto riga per riga. Prima versione Android indipendente senza account, backend o client di rete. Sorgente GPL v3 o successiva. Le scelte di manutenzione sono in [MANUTENZIONE.md](MANUTENZIONE.md).

## Uso e recupero

1. Crea un archivio oppure apri un KDBX. Scegli la memoria locale. Conserva anche una copia separata e verifica di poterla aprire.
2. In Syncthing condividi la cartella con gli altri dispositivi. Dopo lo sblocco autorizza la lettura della cartella condivisa, anche se il file è più in basso. Dal menu dell’archivio puoi cambiare cartella o controllare di nuovo.
3. Il controllo cerca il marcatore .stfolder lungo il percorso autorizzato e le copie con il nome Syncthing nella stessa cartella del file. Funziona con il gestore Android della memoria esterna. Altri gestori o cartelle nascoste possono impedire la verifica. Il marcatore non attesta che le copie siano allineate.
4. Per un conflitto scegli **Confronta**. La verifica utente rimane attiva secondo le impostazioni originali. I conteggi confrontano identificativi, date, posizione, campi e allegati. Non costituiscono un confronto completo della cronologia. A parità di data, differenze nei campi principali o negli allegati sospendono l’unione guidata. Se la copia ha un’altra password, verifica separatamente che sia completa prima di usare **Unisci da …** con le sue credenziali.
5. Con **Unisci e salva** si conserva l’archivio cifrato, si controlla la versione della copia e si esegue il motore originale. Il risultato viene riaperto prima e dopo la scrittura, confrontando anche l’impronta dei byte salvati. Il file di conflitto resta al suo posto. Ricontrolla cronologia, cestino e allegati prima di archiviarlo manualmente. Il file può essere segnalato di nuovo al prossimo sblocco.
6. Se un altro dispositivo cambia l’archivio mentre è aperto, salva le modifiche locali in un file nuovo prima di ricaricare o unire. In caso di interruzione, dalla schermata iniziale scegli **Copie cifrate di recupero**, esporta con un nome nuovo e riapri la copia. Le copie precedenti a un’unione e quelle di un salvataggio interrotto rimangono nello spazio privato fino alla cancellazione dei dati o alla disinstallazione. Possono richiedere la vecchia password.

## Stato di Syncthing

Dalla 0.6.0 il menu **Sincronizzazione** chiede a Ortix, se c'è, se la cartella è condivisa, con chi e se è allineata. Intento, criteri e limiti in [stato-syncthing.md](stato-syncthing.md).

Dalla 0.7.0 l'archivio sta di default in `Ortix/Password`, la cartella che Ortix dà a Password e che da Ortix si condivide: un archivio nuovo nasce lì, uno arrivato da un altro dispositivo compare nella lista, uno che sta altrove ci si porta con una copia verificata. Il file chiave resta sempre fuori. Intento, criteri e limiti in [cartella-predefinita.md](cartella-predefinita.md).

## Confronto riga per riga

Dalla 0.3.0 (attività 78) si apre dal menu dell’archivio con **Confronta con un altro file**, oppure dall’avviso dei conflitti. La schermata dei file mostra **La mia copia** (l’archivio aperto, già salvato) e **L’altra copia** (una copia di conflitto trovata o un file KDBX scelto a mano); con più file diventano **Altra copia 1, 2…**. Poi si vede una differenza per volta, raggruppata per voce: i due valori con **Tieni il mio** e **Tieni l’altro**, nessuno preselezionato, il contatore di quelle da scegliere e un riepilogo prima di salvare. Aggiungere o togliere un file conserva le scelte il cui valore esiste ancora. Spiegazione per l’utente in [guida-confronto.md](guida-confronto.md).

Dalla 0.4.1 ogni differenza indica, quando si può, il valore **★ Consigliato** con data e motivo, distinguendo la prova della cronologia dalle sole date; nessun valore è mai scelto da solo. A parità, con cronologie contraddittorie o senza date non viene consigliato nulla. Non si usano mai date dei file o dei conflitti. Voci con identità diverse ma stesso titolo, nome utente e indirizzo sono proposte come **Possibile doppione**: restano separate se non si conferma l’unione. Unendole resta la prima identità, con i campi che ha solo una delle voci e con una scelta per ogni campo diverso; le versioni di prima vanno nei valori scartati. La logica è in `Suggest.kt` e `Compare.kt`.

Le voci uguali sono conservate da sole. Per quelle diverse si sceglie un valore per ogni campo: titolo, nome utente, password, indirizzo, note, campi personalizzati, allegati, etichette, icona, scadenza, cartella e altro. I dati di una passkey si scelgono insieme, così come quelli di un codice OTP. Password e campi protetti sono nascosti finché non si sceglie **Mostra in chiaro**. Le voci presenti solo in alcune copie o eliminate in una richiedono una decisione. Si salva solo quando non manca nessuna scelta.

Il risultato è un file nuovo e vuoto scelto dall’utente, mai uno di partenza. Viene riletto prima e dopo la scrittura e le impronte delle fonti sono ricontrollate. La base è l’archivio aperto, di cui il nuovo file ha password, cifratura e limiti di cronologia. Cestino, gruppo dei modelli e dati personalizzati dell’archivio possono invece arrivare da un’altra copia, secondo il motore di unione originale, senza una riga di scelta. Le voci escluse sono registrate come eliminate. Se le posizioni scelte mettono due o più cartelle una dentro l’altra, la schermata le nomina e non permette di salvare finché non se ne cambia una. La posizione di una cartella esclusa non blocca mai le altre scelte: se resta perché contiene ancora qualcosa, il messaggio dice dove.

Ogni versione corrente non scelta di una voce mantenuta è salvata come voce separata nella cartella **Valori scartati dal confronto** del nuovo file, così le modifiche successive non la tagliano anche con cronologia a zero o limitata. Lì finiscono, come testo, anche nome, note e altri valori scartati di cartelle e archivio (non la posizione, né il contenuto delle icone). La cartella è esclusa da ricerca e digitazione automatica, ma si apre normalmente e contiene vecchie password: va cancellata a mano quando non serve più. Le voci escluse con **Non includere** e le loro cronologie non vengono copiate. La cronologia continua a ricevere le versioni di tutte le copie, ma resta soggetta ai limiti.

Limiti: il nuovo file non sostituisce da solo il vecchio e le copie di conflitto restano; vanno spostate a mano dopo il controllo. La cronologia può essere accorciata da modifiche successive secondo le impostazioni dell’archivio, che il confronto non cambia. Ripetendo confronti, le cartelle dei valori scartati si accumulano. Solo KDBX. Con chiave hardware le copie salvate da un altro dispositivo possono non aprirsi (non provato). Se l’app si blocca, le scelte si perdono. Se succede mentre si sceglie dove salvare può restare un file vuoto (non provato).

## Limiti generali

Il fornitore di documenti Android non garantisce scrittura atomica né un blocco fra dispositivi. Resta una finestra di concorrenza durante la scrittura. Serve spazio locale aggiuntivo per i file temporanei e le copie. Sincronizzare non sostituisce un backup. Il controllo avviene nella schermata principale dell’archivio, al ritorno e ogni 30 secondi mentre è attiva. I widget aprono l’app e mostrano solo l’ultimo conteggio disponibile. Una sola cartella autorizzata alla volta. Con chiave hardware il confronto di una copia salvata da un altro dispositivo può non riuscire: l’app si ferma senza scrivere (non provato). Lo stato da Ortix si legge aprendo quella finestra o al controllo automatico: non si aggiorna mentre la finestra è aperta.

## Verifica riproducibile

- Test locali originali per app e database, più FolderRulesTest per nomi e limiti del percorso.
- CompareTest su AOSP crea cinque copie fittizie (KDBX 3.1 e 4, password diversa) e controlla scelte, dati conservati, rifiuti e fonti identiche.
- ArchiveTest su AOSP crea dati fittizi, esercita lettura, riscrittura e unione, simula troncamento e interruzione durante la copia. Le passkey sono campi compatibili con valori fittizi. Nessun accesso a servizi reali.
- Con KeePassXC confrontare i file dei test prima e dopo, le stringhe dei campi, gli identificativi, la cronologia e i byte degli allegati. Controllare anche il risultato dell’unione con due modifiche, una cancellazione e un allegato nuovo.
- Verificare su AOSP avvio, permessi, cartella superiore, file con suffisso di conflitto e copia precedente. Controllare firma, manifest e checksum della consegna. Per i risultati e i limiti effettivi consultare il rapporto accanto all’APK.
