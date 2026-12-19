# Import und SingleFile

[Handbuch](../README.md) · [Regeln](#functional-specification) · [Nachweise](#verification-by-rule)

## Anleitung
<!-- doc: id=import.task kind=task audience=user -->
<!-- relates: IMPORT-01 IMPORT-02 IMPORT-03 -->

**Eine Rechnung ablegen, ohne das Original zu ersetzen**

1. Öffne **Archiv → Datei importieren …** oder **SingleFile-Datei übernehmen …**. Beide Wege führen zum selben Dialog. Das Ausgangsdokument bleibt erhalten.

2. Prüfe bei `Rechnung-2026-4711.pdf` den vorgeschlagenen Unterordner und den endgültigen Namen. Eine [Namensregel](../../README.md#namensregeln-bearbeiten) kann einen vorhandenen Unterordner auswählen. Schalte den Vorschlag ab, wenn du den Zielort selbst bestimmen möchtest.

3. Ergänze Tags und bestätige erst nach der Bestandsprüfung mit **Ablegen**. Bei einer Kollision übernimm einen freien Namen. Öffne die neue Datei und prüfe die Stichwörter.

## Functional specification

| ID | Ausgangslage und Handlung | Erwartetes Ergebnis |
| --- | --- | --- |
| IMPORT-01 | Eine Namensregel trifft zu und nach der Vorschau ändert sich das Ziel. | Der Name wird am endgültigen Ort vorgeschlagen. Ungültige Änderungen werden bei der Ablage abgewiesen. |
| IMPORT-02 | Eine Quelle fällt während des Schreibauftrags aus. | Der Entwurf kann nach Behebung des Fehlers erneut verwendet werden. |
| IMPORT-03 | Ein SingleFile-Export wird beim Programmstart übergeben. | Die Anwendung öffnet das gemeinsame Importformular für die HTML-Datei. |

## Aufbau
<!-- doc: id=import.implementation kind=implementation audience=developer -->
<!-- relates: IMPORT-01 IMPORT-02 IMPORT-03 -->

[NamingRules](../../src/main/java/de/neitzel/archiver/core/NamingRules.java#L99) wertet die Regeln in Reihenfolge am Namen ohne Endung aus. [Placement](../../src/main/java/de/neitzel/archiver/core/Placement.java#L36) begrenzt das Ziel auf reale Archivordner. [ImportDialog](../../src/main/java/de/neitzel/archiver/ui/ImportDialog.java#L194) erzeugt den Hintergrundauftrag. Der endgültige Schreibpfad prüft die Auswahl erneut, da sich Ordner und Belegung zwischen Vorschau und Bestätigung ändern können.

## Betrieb und Wiederherstellung
<!-- doc: id=import.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: IMPORT-01 IMPORT-02 IMPORT-03 -->

Bei einer Fehlermeldung prüfe, ob die Quelldatei noch lesbar und der Platz am Ziel noch frei ist. Erhalte den Entwurf und wiederhole die Ablage nach Korrektur. Bei unterbrochener Bestandsprüfung wähle **Neu einlesen**. Kontrolliere zuerst, ob der Beleg bereits existiert. Eine erneute erfolgreiche Ablage erzeugt eine weitere Identität.

## Verification by rule

| Regel | Umsetzung | Prüfbeleg und Grenze |
| --- | --- | --- |
| IMPORT-01 | [NamingRules](../../src/main/java/de/neitzel/archiver/core/NamingRules.java#L99), [Placement](../../src/main/java/de/neitzel/archiver/core/Placement.java#L36) | **Belegt** · [DocumentWorkflowTest](../../src/test/java/de/neitzel/archiver/core/DocumentWorkflowTest.java#L166) · Der Test ändert die Voraussetzungen zwischen Vorschlag und Ablage. |
| IMPORT-02 | [ImportDialog](../../src/main/java/de/neitzel/archiver/ui/ImportDialog.java#L194) | **Belegt** · [ImportDialogIT](../../src/test/java/de/neitzel/archiver/ui/ImportDialogIT.java#L133) · Die Prüfung erzeugt einen Fehler und kontrolliert den erhaltenen Entwurf sowie den zweiten Versuch. |
| IMPORT-03 | [ArchiveBrowser](../../src/main/java/de/neitzel/archiver/ui/ArchiveBrowser.java), [ImportDialog](../../src/main/java/de/neitzel/archiver/ui/ImportDialog.java) | **Belegt** · [ImportDialogIT](../../src/test/java/de/neitzel/archiver/ui/ImportDialogIT.java#L233) · Der Integrationstest verwendet den Aufruf aus dem Archivfenster. |

Die Failsafe-Prüfungen laufen erst mit `./mvnw verify`. Eine Prüfung des aufrufenden Browsers oder seines Exportformats ist darin nicht enthalten.
