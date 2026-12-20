# Designer und Buildinformationen

[Handbuch](../README.md) · [Regeln](#functional-specification) · [Nachweise](#verification-by-rule)

## Anleitung
<!-- doc: id=preview-tools.task kind=task audience=user -->
<!-- relates: TOOLS-01 TOOLS-02 TOOLS-03 -->

**Eine geänderte Oberfläche mit Beispieldaten prüfen**

1. Öffne `ImportForm.fxml` im Neitzel Designer. Wähle **Form preview → Build and Refresh** und **Import · Namenskollision**. Starte die interaktive Vorschau.

2. Übernimm den freien Namen und prüfe den endgültigen Zielpfad. Vergleiche den gesperrten Zustand während des Schreibauftrags mit dem Beispiel **Import · Ablage läuft**.

3. Beende die Vorschau. Prüfe bei einem regulären Programmstart über **Hilfe → Über Archiver …** die Versions- und Modulhinweise unabhängig von einem geöffneten Archiv.

## Functional specification

| ID | Ausgangslage und Handlung | Erwartetes Ergebnis |
| --- | --- | --- |
| TOOLS-01 | Die importierte Beispieldatei kollidiert mit einem vorhandenen Namen. | Die Übernahme ändert den gebundenen Entwurf. Beim Schließen wird das temporäre Beispiel entfernt. |
| TOOLS-02 | Die Dokumentvorschau wechselt den Inhalt und wird geschlossen. | Tag-Quellen und Viewer werden beim Schließen freigegeben. |
| TOOLS-03 | Das Infofenster wird ohne geöffnetes Archiv aufgerufen. | Lizenztext und gruppierte Projektmodule können angezeigt werden. |

## Aufbau
<!-- doc: id=preview-tools.implementation kind=implementation audience=developer -->
<!-- relates: TOOLS-01 TOOLS-02 TOOLS-03 -->

Die [Projektkonfiguration](../../neitzel-fx-designer.json) aktiviert das Profil `designer-preview`. Die [Beispiele](../../src/designer/resources/META-INF/neitzel-fx-designer/examples.properties) liefern kontrollierte Zustände über Testquellen. [ImportExamples](../../src/designer/java/de/neitzel/archiver/ui/ImportExamples.java#L145) steuert den absichtlich angehaltenen Import. Die reguläre Anwendung zeigt Lizenzangaben aus [ProjectCredits](../../src/main/java/de/neitzel/archiver/ui/ProjectCredits.java) über [AboutDialog](../../src/main/java/de/neitzel/archiver/ui/AboutDialog.java).

## Betrieb und Wiederherstellung
<!-- doc: id=preview-tools.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: TOOLS-01 TOOLS-02 TOOLS-03 -->

Prüfe bei einer leeren Beispielauswahl den Kontext `archiver`, JDK 25 und den Pfad der lokalen Worker. Rechnerabhängige Einstellungen bleiben im ignorierten Designer-Verzeichnis. Wiederhole die Prüfung nach einem Neuaufbau und baue das Desktop-Image ohne Vorschauprofil. Weitere Szenarien stehen in der [Designer-Anleitung](../../README.md#neitzel-designer-einrichten).

## Verification by rule

| Regel | Umsetzung | Prüfbeleg und Grenze |
| --- | --- | --- |
| TOOLS-01 | [ImportExamples](../../src/designer/java/de/neitzel/archiver/ui/ImportExamples.java) | **Belegt** · [ImportExamplesTest](../../src/designer/test/java/de/neitzel/archiver/ui/ImportExamplesTest.java#L24) · Die Prüfung vergleicht den neuen Namen und das entfernte Verzeichnis. |
| TOOLS-02 | [SavedDocuments](../../src/designer/java/de/neitzel/archiver/preview/SavedDocuments.java) | **Belegt** · [SavedDocumentsTest](../../src/designer/test/java/de/neitzel/archiver/preview/SavedDocumentsTest.java#L22) · Der Test prüft die Bindung und den geschlossenen Viewer. |
| TOOLS-03 | [AboutDialog](../../src/main/java/de/neitzel/archiver/ui/AboutDialog.java), [ProjectCredits](../../src/main/java/de/neitzel/archiver/ui/ProjectCredits.java) | **Belegt** · [ArchiveWindowsTest](../../src/test/java/de/neitzel/archiver/ui/ArchiveWindowsTest.java#L58) · Die Prüfung vergleicht unter anderem Text und Modulreihenfolge. |

Die Provider-Prüfungen laufen mit dem Maven-Profil `designer-preview`. Sie prüfen die Testdaten und Bindungen unabhängig von der installierten IntelliJ-Erweiterung.
