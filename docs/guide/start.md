# Archivfenster und Erfassung

[Handbuch](../README.md) · [Regeln](#functional-specification) · [Nachweise](#verification-by-rule)

## Anleitung
<!-- doc: id=start.task kind=task audience=user -->
<!-- relates: OPEN-01 OPEN-02 OPEN-03 OPEN-04 -->

**Erste Sitzung mit einem Testordner**

1. Lege einen Testordner mit einer Textdatei an. Öffne ihn über **Archiv → Archiv schreibgeschützt öffnen …**. Kontrolliere die Datei im Stammordner. Die Statusleiste zeigt an, solange die Liste unvollständig ist.

2. Schließe das Archiv. Öffne es jetzt regulär. Nach der Prüfung kannst du Tags setzen. Öffne einen zweiten Testordner. Jedes Archiv hat sein eigenes Fenster. Das letzte bleibt nach dem Schließen des Archivs leer.

3. Prüfe unter **Hilfe → Über Archiver …** die Version. Bei einem Neustart ohne Argument kann das zuletzt erfolgreich geöffnete Archiv direkt wieder erscheinen.

## Functional specification

| ID | Ausgangslage und Handlung | Erwartetes Ergebnis |
| --- | --- | --- |
| OPEN-01 | Ein Ordner ohne Katalog wird schreibgeschützt eingelesen. | Dateien sind sichtbar und es entsteht kein `archiver.sqlite`. |
| OPEN-02 | Die Erfassung ist noch unterbrochen und ein sichtbares Dokument wird vorab geöffnet. | Die Vorschau lässt sich lesen. Die provisorische Zeile sperrt die Tag-Bearbeitung. |
| OPEN-03 | Ein erfolgreicher Zugriff wird als zuletzt verwendetes Archiv gespeichert. | Der erneute Zugriff über die Historie kennt den Öffnungsmodus. |
| OPEN-04 | Eine ungültige Konfiguration oder ein fremder Datenbankinhalt wird erkannt. | Die vorhandenen Daten werden bei der Ablehnung nicht überschrieben. |

## Aufbau
<!-- doc: id=start.implementation kind=implementation audience=developer -->
<!-- relates: OPEN-01 OPEN-02 OPEN-03 OPEN-04 -->

[ArchiveBrowser](../../src/main/java/de/neitzel/archiver/ui/ArchiveBrowser.java) priorisiert sichtbare Ordner und startet Hintergrundarbeit. [LocalArchive](../../src/main/java/de/neitzel/archiver/core/LocalArchive.java#L467) ermittelt den Bestand und veröffentlicht eine geprüfte Sicht. Die gespeicherten Ordner aus [ArchiveCatalog](../../src/main/java/de/neitzel/archiver/core/ArchiveCatalog.java#L304) verkürzen die Wartezeit. Eine Vorschau kann zu einer anderen Dateifassung gehören und erhält erst nach der Prüfung deren Metadaten.

## Betrieb und Wiederherstellung
<!-- doc: id=start.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: OPEN-01 OPEN-02 OPEN-03 OPEN-04 -->

Prüfe bei einer unerwartet leeren Liste zuerst Fenster, Ordner und Fortschritt. **Neu einlesen** wiederholt eine abgebrochene Erfassung. Schließe die Sitzung vor dem Kopieren der Daten. Bereits begonnene Schreibarbeiten dürfen auslaufen. Wenn ein fremdes `archiver.sqlite` oder eine ungültige `.config` gemeldet wird, sichere den Ordner unverändert und kläre seine Herkunft.

## Verification by rule

| Regel | Umsetzung | Prüfbeleg und Grenze |
| --- | --- | --- |
| OPEN-01 | [LocalArchive](../../src/main/java/de/neitzel/archiver/core/LocalArchive.java#L417) | **Belegt** · [LocalArchiveTest](../../src/test/java/de/neitzel/archiver/core/LocalArchiveTest.java#L151) · Die Prüfung vergleicht auch die Bytes eines vorhandenen Katalogs. |
| OPEN-02 | [LocalArchive](../../src/main/java/de/neitzel/archiver/core/LocalArchive.java#L882), [ArchiveBrowser](../../src/main/java/de/neitzel/archiver/ui/ArchiveBrowser.java#L1850) | **Belegt** · [ArchivePriorityTest](../../src/test/java/de/neitzel/archiver/ui/ArchivePriorityTest.java#L61) · Der Test hält den Scan gezielt an und überprüft das spätere Freischalten. |
| OPEN-03 | [UserSettings](../../src/main/java/de/neitzel/archiver/ui/UserSettings.java#L156) | **Belegt** · [UserSettingsTest](../../src/test/java/de/neitzel/archiver/ui/UserSettingsTest.java#L57), [ArchiveWindowsTest](../../src/test/java/de/neitzel/archiver/ui/ArchiveWindowsTest.java#L117) · Die Einstellungen werden erneut eingelesen. Ein Fenstertest prüft das Schließen. |
| OPEN-04 | [ArchiveCatalog](../../src/main/java/de/neitzel/archiver/core/ArchiveCatalog.java#L116), [FolderRules](../../src/main/java/de/neitzel/archiver/core/FolderRules.java#L88) | **Belegt** · [LocalArchiveTest](../../src/test/java/de/neitzel/archiver/core/LocalArchiveTest.java#L186) · Die Prüfung liest die Ausgangsdaten nach dem Fehler zurück. |

Die Fensterprüfungen decken den JavaFX-Ablauf ab. Startersymbole, Dateizuordnung und Systemmenüs müssen zusätzlich im jeweiligen Desktop-Image geprüft werden.
