# Identität, Tags und Dateiaktionen

[Handbuch](../README.md) · [Regeln](#functional-specification) · [Nachweise](#verification-by-rule)

## Anleitung
<!-- doc: id=identity.task kind=task audience=user -->
<!-- relates: ENTRY-01 ENTRY-02 ENTRY-03 ENTRY-04 ENTRY-05 ENTRY-06 -->

**Verschieben, Kopieren und frühere Einträge zuordnen**

1. Klicke in die Spalte **Tags**, tippe ein Stichwort und bestätige mit **Enter**. Schließen mit **Esc** lässt gespeicherte Änderungen bestehen.

2. Verwende **Bestand → Verschieben oder umbenennen …**, um die Identität zu erhalten. Wähle **Kopie ablegen …** für einen unabhängigen Eintrag. Prüfe bei einer Mehrfachauswahl die Anzahl in der Statusleiste. **Strg/Cmd+A** bezieht sich auf die aktuelle Seite.

3. Nach einem externen Umzug starte **Neu einlesen**. Gibt es mehrere passende Kopien, öffne **Bestand → Frühere Archiveinträge zuordnen …**. Vergleiche Pfad und Inhalt, bevor du Tags und Leseposition einzeln übernimmst.

## Functional specification

| ID | Ausgangslage und Handlung | Erwartetes Ergebnis |
| --- | --- | --- |
| ENTRY-01 | Ein bekanntes Dokument wird verschoben, danach entsteht eine Kopie. | Die Verschiebung bewahrt die Identität. Die Kopie erhält eine eigene Zuordnung. |
| ENTRY-02 | Zwei neue Dateien könnten ein früherer Eintrag sein. | Die frühere Zuordnung wartet auf eine ausdrückliche Auswahl. |
| ENTRY-03 | Bei zwei ausgewählten Dateien ist das zweite Ziel belegt. | Auch die erste Datei bleibt am Ausgangsort. |
| ENTRY-04 | Eine Datei erhält direkt in der Liste Tags. | Die Änderung lässt sich anschließend aus dem Archiv lesen. |
| ENTRY-05 | In der Tabelle sind mehrere Zeilen markiert. | Einzeldateiaktionen sind gesperrt. Die Anzeige nennt die Anzahl der markierten Zeilen. |
| ENTRY-06 | Während der Ausführung schlägt die Aktualisierung des Suchindex fehl. | Datei, Pfad, Katalog und bisheriger Suchtreffer bleiben im geprüften Fehlerfall konsistent. |

## Aufbau
<!-- doc: id=identity.implementation kind=implementation audience=developer -->
<!-- relates: ENTRY-01 ENTRY-02 ENTRY-03 ENTRY-04 ENTRY-05 ENTRY-06 -->

[LocalArchive](../../src/main/java/de/neitzel/archiver/core/LocalArchive.java#L1316) schreibt Tag-Änderungen für den aktiven Eintrag. Eine automatische Zuordnung setzt eine eindeutige Beziehung voraus. [ArchiveFiles](../../src/main/java/de/neitzel/archiver/core/ArchiveFiles.java#L62) berücksichtigt Serverbindungen vor einer Sammelaktion. Bei einer Umbenennung aktualisiert der Index den Namen und erhält den vorhandenen Dokumenttext.

## Betrieb und Wiederherstellung
<!-- doc: id=identity.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: ENTRY-01 ENTRY-02 ENTRY-03 ENTRY-04 ENTRY-05 ENTRY-06 -->

Ein belegtes Ziel, ein Unterordner des verschobenen Ordners oder eine unzulässige Endung kann die gesamte Aktion verhindern. Prüfe die vollständige Auswahl auf [gebundene E-Mails](mail.md). Trenne unabhängige Einträge, korrigiere den Zielort und aktualisiere danach die Ansicht. Entferne keine Bindungen manuell aus SQLite.

## Verification by rule

| Regel | Umsetzung | Prüfbeleg und Grenze |
| --- | --- | --- |
| ENTRY-01 | [LocalArchive](../../src/main/java/de/neitzel/archiver/core/LocalArchive.java#L1203), [DocumentIdentity](../../src/main/java/de/neitzel/archiver/core/DocumentIdentity.java) | **Belegt** · [DocumentWorkflowTest](../../src/test/java/de/neitzel/archiver/core/DocumentWorkflowTest.java#L30) · IDs und Metadaten werden vor und nach den Aktionen verglichen. |
| ENTRY-02 | [DocumentIdentity](../../src/main/java/de/neitzel/archiver/core/DocumentIdentity.java) | **Belegt** · [DocumentWorkflowTest](../../src/test/java/de/neitzel/archiver/core/DocumentWorkflowTest.java#L70) · Eine nicht gewählte Kopie bleibt ohne die früheren Tags. |
| ENTRY-03 | [LocalArchive](../../src/main/java/de/neitzel/archiver/core/LocalArchive.java#L1219), [ArchiveFiles](../../src/main/java/de/neitzel/archiver/core/ArchiveFiles.java) | **Belegt** · [ArchiveFilesTest](../../src/test/java/de/neitzel/archiver/core/ArchiveFilesTest.java#L154) · Der Test prüft die Quelle und den freien Zielpfad. |
| ENTRY-04 | [ArchiveBrowser](../../src/main/java/de/neitzel/archiver/ui/ArchiveBrowser.java#L1850), [LocalArchive](../../src/main/java/de/neitzel/archiver/core/LocalArchive.java#L1316) | **Belegt** · [ArchivePriorityTest](../../src/test/java/de/neitzel/archiver/ui/ArchivePriorityTest.java#L271) · Der Test öffnet die Eingabe in der Liste und liest die gespeicherten Werte zurück. |
| ENTRY-05 | [FolderContents](../../src/main/java/de/neitzel/archiver/ui/FolderContents.java) | **Belegt** · [FolderContentsSelectionTest](../../src/test/java/de/neitzel/archiver/ui/FolderContentsSelectionTest.java#L68) · Die Prüfung berücksichtigt auch eine erhaltene Auswahl außerhalb der aktuellen Seite. |
| ENTRY-06 | [LocalArchive](../../src/main/java/de/neitzel/archiver/core/LocalArchive.java#L1203), [ArchiveFiles](../../src/main/java/de/neitzel/archiver/core/ArchiveFiles.java) | **Belegt** · [ArchiveFilesTest](../../src/test/java/de/neitzel/archiver/core/ArchiveFilesTest.java#L179) · Ein Datenbanktrigger erzwingt den Fehler vor dem Vergleich der drei Sichten. |

Die geprüfte Rückabwicklung bei einem Indexfehler belegt keinen Schutz vor beliebigen Datenträgerausfällen.
