# Ordnergrenzen und Sichtbarkeit

[Handbuch](../README.md) · [Regeln](#functional-specification) · [Nachweise](#verification-by-rule)

## Anleitung
<!-- doc: id=rules.task kind=task audience=user -->
<!-- relates: FOLDER-01 FOLDER-02 -->

**Erlaubte Ablagen von ausgeblendeten Dateien unterscheiden**

1. Wähle **Bestand → Ordnerregeln …**. Erlaube im Testordner bei leerer Ausgangsliste nur `pdf` und `md`. Prüfe die Vorschau der betroffenen Dateien und Ordner vor dem Speichern.

2. Eine vorhandene TXT-Datei bleibt am Ort. Prüfe in **Formatregel**, ob die aktuelle Regel ihre erneute Ablage erlaubt.

3. Fehlt die Datei in der Liste, prüfe zusätzlich **Ordnerkonfiguration** und die allgemeinen Einstellungen für ausgeblendete Dateien. Ein Sichtbarkeitsfilter ändert die Zulässigkeit der Ablage nicht.

## Functional specification

| ID | Ausgangslage und Handlung | Erwartetes Ergebnis |
| --- | --- | --- |
| FOLDER-01 | Ein allgemeiner Unterordner innerhalb eines Mail-Teilbaums setzt die Liste zurück. | Die EML-Grenze bleibt wirksam. Vorhandene Verstöße bleiben sichtbar. |
| FOLDER-02 | Globale und geerbte Ausdrücke blenden Dateinamen aus. | Die sichtbare Auswahl schrumpft, die Katalogeinträge bleiben erhalten. |

## Aufbau
<!-- doc: id=rules.implementation kind=implementation audience=developer -->
<!-- relates: FOLDER-01 FOLDER-02 -->

[FolderRules](../../src/main/java/de/neitzel/archiver/core/FolderRules.java#L148) kombiniert die Ausgangsliste mit Zu- und Abgängen. Ein Mail-Teilbaum begrenzt das Ergebnis auf höchstens EML. [Placement](../../src/main/java/de/neitzel/archiver/core/Placement.java#L36) liest die Kette vom Stamm zum Ziel. [HiddenFiles](../../src/main/java/de/neitzel/archiver/ui/HiddenFiles.java) filtert die Ansicht separat. Die [JSON-Beispiele](../../README.md#ordnerregeln) zeigen die Schreibweise und die Bedeutung der Felder.

## Betrieb und Wiederherstellung
<!-- doc: id=rules.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: FOLDER-01 FOLDER-02 -->

Bewahre lokale `.config`-Dateien beim Umzug auf. Bearbeite immer den Ordner, dessen Regeln du ändern willst. Bei unerwarteten Verstößen prüfe auch die Elternordner. Isoliere ungültige JSON-Werte auf einer Kopie, beseitige den Syntaxfehler und lies die Kopie erneut ein. Prüfe vor dem Übernehmen auch fremde Zusatzfelder.

## Verification by rule

| Regel | Umsetzung | Prüfbeleg und Grenze |
| --- | --- | --- |
| FOLDER-01 | [FolderRules](../../src/main/java/de/neitzel/archiver/core/FolderRules.java#L148) | **Belegt** · [LocalArchiveTest](../../src/test/java/de/neitzel/archiver/core/LocalArchiveTest.java#L67) · Der Test kombiniert mehrere Ebenen mit Rücksetzungen. |
| FOLDER-02 | [HiddenFiles](../../src/main/java/de/neitzel/archiver/ui/HiddenFiles.java) | **Belegt** · [HiddenFilesTest](../../src/test/java/de/neitzel/archiver/ui/HiddenFilesTest.java#L45) · Verglichen werden gefilterte Ansicht und vollständiger Bestand. |

Ein Sichtbarkeitsfilter ist keine Zugriffskontrolle. Sichere private Dateien genauso wie den übrigen Bestand.
