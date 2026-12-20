# Lokale Mailkonten und Serverabgleich

[Handbuch](../README.md) · [Regeln](#functional-specification) · [Nachweise](#verification-by-rule)

## Anleitung
<!-- doc: id=mail.task kind=task audience=user -->
<!-- relates: MAIL-01 MAIL-02 MAIL-03 MAIL-04 MAIL-05 -->

**Einen EML-Bestand einrichten und kontrolliert ergänzen**

1. Öffne **Mail → Mailkonten verwalten … → Neues Mailkonto …**. Verwende etwa `Mail/Privat`. Ein vorhandener EML-Ordner ist möglich. Verwende für ein zweites Konto `Mail/Buero`, keinen Unterordner von `Mail/Privat`.

2. Prüfe den lokalen Bestand. Stelle nur bei gewünschtem Abruf über **Serververbindung …** IMAP oder JMAP ein. Aktiviere den Abgleich und wähle **Abrufen ohne Löschen**.

3. Vergleiche die lokalen Nachrichten mit dem Bericht. Starte anschließend **Prüflauf ohne Löschen**. Der getrennte [Löschlauf](retention.md) setzt eine weitere Entscheidung voraus.

## Functional specification

| ID | Ausgangslage und Handlung | Erwartetes Ergebnis |
| --- | --- | --- |
| MAIL-01 | Ein leeres und ein vorhandenes EML-Verzeichnis werden als getrennte Konten eingerichtet. | Beide lassen sich lokal nutzen. Überlappende Kontowurzeln werden abgelehnt. |
| MAIL-02 | Beim IMAP-Abruf fällt eine Nachricht nach einer erfolgreichen Übertragung aus. | Der erste Download bleibt durchsuchbar. Die unvollständige EML wird nicht veröffentlicht. |
| MAIL-03 | Eine Auswahl enthält den Vorfahren einer noch gebundenen E-Mail. | Die Bindung verhindert das gemeinsame Verschieben oder Löschen. |
| MAIL-04 | Ein lokales Mailkonto wird in den Papierkorb gelegt und wiederhergestellt. | Das Konto verschwindet vorübergehend aus der Liste und behält sein Profil. |
| MAIL-05 | Die aktive Verbindung wechselt von aktiviert zu geprüft und anschließend freigegeben. | Die Schaltflächen erlauben den Löschlauf erst nach der Freigabe. |

## Aufbau
<!-- doc: id=mail.implementation kind=implementation audience=developer -->
<!-- relates: MAIL-01 MAIL-02 MAIL-03 MAIL-04 MAIL-05 -->

[MailAccounts](../../src/main/java/de/neitzel/archiver/archive/MailAccounts.java#L216) ordnet die Freigaben der aktuellen Verbindung und dem Archivstandort zu. IMAP verarbeitet Nachrichten über UID und Postfachkontext. JMAP verwaltet Konto, Mitgliedschaften und Änderungsstände. [ArchiveFiles](../../src/main/java/de/neitzel/archiver/core/ArchiveFiles.java#L62) schützt aktive und ungeklärte Bindungen auch bei Aktionen auf übergeordneten Ordnern.

## Betrieb und Wiederherstellung
<!-- doc: id=mail.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: MAIL-01 MAIL-02 MAIL-03 MAIL-04 MAIL-05 -->

Bei abgebrochenem Abruf kontrolliere die bereits vorhandenen Nachrichten, korrigiere die Ursache und wiederhole den Abruf ohne Löschen. Ändere gebundene EML-Dateien nicht außerhalb der Anwendung. Nach einem Umzug prüfe zuerst das Archiv offline, dann Standort, Serverprofil und Verfügbarkeit der Zugangsdaten. Alte MailArchive-Konfigurationen richten keine neuen Konten automatisch ein.

## Verification by rule

| Regel | Umsetzung | Prüfbeleg und Grenze |
| --- | --- | --- |
| MAIL-01 | [MailAccounts](../../src/main/java/de/neitzel/archiver/archive/MailAccounts.java), [LocalArchive](../../src/main/java/de/neitzel/archiver/core/LocalArchive.java#L946) | **Belegt** · [MailAccountsTest](../../src/test/java/de/neitzel/archiver/archive/MailAccountsTest.java#L29) · Die Prüfung nutzt eine neue und eine vorhandene Struktur. |
| MAIL-02 | [ImapImport](../../src/main/java/de/neitzel/archiver/archive/ImapImport.java#L471) | **Belegt** · [ImapImportTest](../../src/test/java/de/neitzel/archiver/archive/ImapImportTest.java#L150) · Der Folgelauf nutzt bereits gesicherte Daten. |
| MAIL-03 | [ArchiveFiles](../../src/main/java/de/neitzel/archiver/core/ArchiveFiles.java#L62), [TrashStore](../../src/main/java/de/neitzel/archiver/core/TrashStore.java#L185) | **Belegt** · [ArchiveFilesTest](../../src/test/java/de/neitzel/archiver/core/ArchiveFilesTest.java#L105), [TrashStoreTest](../../src/test/java/de/neitzel/archiver/core/TrashStoreTest.java#L118) · Die Tests vergleichen Dateien und übergeordnete Ordner. |
| MAIL-04 | [TrashStore](../../src/main/java/de/neitzel/archiver/core/TrashStore.java#L274), [ArchiveDatabase](../../src/main/java/de/neitzel/archiver/archive/ArchiveDatabase.java) | **Belegt** · [MailFileActionsTest](../../src/test/java/de/neitzel/archiver/archive/MailFileActionsTest.java#L24) · Der Test prüft auch die Bereinigung bei endgültiger Löschung. |
| MAIL-05 | [MailControls](../../src/main/java/de/neitzel/archiver/ui/MailControls.java), [MailAccountModel](../../src/main/java/de/neitzel/archiver/ui/MailAccountModel.java) | **Belegt** · [MailControlsTest](../../src/test/java/de/neitzel/archiver/ui/MailControlsTest.java#L62) · Die Prüfung vergleicht die verfügbaren Aktionen nach jedem Zustandswechsel. |

Die IMAP-Fixture und der JMAP-Testclient ersetzen kein Produktivkonto. Zugangsdaten, Serverrichtlinien und Systemschlüsselbund müssen vor Ort geprüft werden.
