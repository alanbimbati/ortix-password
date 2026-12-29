# Origine di Ortix Password

Base locale e remota di sola lettura [Kunzisoft/KeePassDX 4.6.3](https://github.com/Kunzisoft/KeePassDX/tree/4.6.3), commit e0500775e1d32b6deced41e5e3bb2ea4738b77c9, Jeremy Jamet e collaboratori. Derivato indipendente della variante Libre, GPL v3 o successiva. Rimangono le attribuzioni, le licenze in LICENSE e LICENSES, i collegamenti al progetto originario e i limiti dei temi della variante Libre. Il README principale descrive il progetto di origine.

## Differenze da preservare

- Package applicativo e firma indipendenti. Namespace Java originale per classi, risorse e JNI. Solo variante Libre. Android 5 minimo per usare NDK 28.2.13676358 e CMake 3.22.1 locali. Nessuna modifica in crypto/src, né ai lettori, agli scrittori o al motore di unione. In crypto/build.gradle.kts solo -ffile-prefix-map, per non includere nelle librerie native i percorsi del computer di compilazione.
- Manifest senza backup e senza interrogazione dei Play Services. Risorse italiane e inglesi, logo Ortix, colori del tema predefinito e due widget. AppUtil esclude il servizio Google dalla lista suggerita.
- In Database.reloadData il parametro opzionale destination consente una lettura indipendente per confronto e verifica. Mantiene il comportamento originale se omesso. Il codice Ortix in app/src/main/java/it/ortix/password gestisce confronto, copie e documenti. Le attività di selezione e di gruppo collegano l’interfaccia. UriUtil conserva il permesso di lettura dell’albero scelto.
- Dalla 0.2.0 Database espone in sola lettura databaseKDBX. Compare, CompareSession e CompareActivity usano lettori, scrittori e DatabaseKDBXMerger originali; il confronto sospende temporaneamente nella copia in memoria l’elenco degli oggetti eliminati, poi applica le scelte.
- ContextualDatabase conserva in memoria l’impronta dell’archivio e la conferma della copia. Le azioni Load, Reload, Save e Merge controllano i flussi. I file di recupero sono nella directory privata app_recovery, separata dalla cache dei binari pulita al blocco.

Per confrontare una correzione usare `git diff 4.6.3..HEAD --stat` e `git diff 4.6.3..HEAD -- crypto/src database/src/main`. Verificare anche la provenienza del nuovo tag prima di integrarlo in un branch dedicato. Per la distribuzione consegnare sorgente corrispondente, avvisi e licenze insieme al binario.
