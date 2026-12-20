# Text, HTML und Anhänge

[Handbuch](../README.md) · [Regeln](#functional-specification) · [Nachweise](#verification-by-rule)

## Anleitung
<!-- doc: id=preview.task kind=task audience=user -->
<!-- relates: VIEW-01 VIEW-02 VIEW-03 VIEW-04 VIEW-05 -->

**Eine gespeicherte Webseite oder Nachricht prüfen**

1. Öffne die HTML-Datei zunächst ohne externe Medien. Archivierte Inhalte sind sofort nutzbar. **Externe Medien laden** kann Bildserver kontaktieren. Verwende die Freigabe nur für den gewünschten Tab.

2. Bei falsch dargestellten Umlauten in TXT wechsle **Zeichenkodierung** von **Auto** auf die bekannte Kodierung. Vergleiche den Text mit dem Original. Die vereinfachte RTF-Ansicht eignet sich nur eingeschränkt für Tabellen und Felder.

3. Wähle im EML-Tab einen Anhang. Speichere ihn bei Bedarf in einem getrennten Zielordner und prüfe den Dateinamen vor dem Öffnen. Das gespeicherte EML bleibt das Original.

## Functional specification

| ID | Ausgangslage und Handlung | Erwartetes Ergebnis |
| --- | --- | --- |
| VIEW-01 | Eine HTML-Datei wird in einem Dokument-Tab geöffnet. | Der Viewer startet mit gesperrten externen Bildern. |
| VIEW-02 | Gespeichertes HTML enthält Skripttext und einen Artikel. | Der Artikel gelangt in den Suchtext. Verborgener Skripttext bleibt außen vor und die Datei unverändert. |
| VIEW-03 | Für eine TXT-Datei wird eine unpassende Kodierung erzwungen. | Ungültige Bytefolgen können als Ersetzungen kenntlich werden. |
| VIEW-04 | Eine Nachricht mit mehreren MIME-Teilen wird gelesen und ein Anhang exportiert. | Der extrahierte Inhalt liegt separat vor. Die EML bleibt unverändert. |
| VIEW-05 | Ein HTML-Tab erhält die Freigabe für externe Bilder. | Die Freigabe gilt nur für den gewählten Tab und endet mit ihm. |

## Aufbau
<!-- doc: id=preview.implementation kind=implementation audience=developer -->
<!-- relates: VIEW-01 VIEW-02 VIEW-03 VIEW-04 VIEW-05 -->

[PlainText](../../src/main/java/de/neitzel/archiver/document/PlainText.java#L51) dekodiert die begrenzte Vorschau. [DocumentContent](../../src/main/java/de/neitzel/archiver/document/DocumentContent.java#L238) liest gespeichertes HTML für die Ansicht, während die Suche eine bereinigte Textdarstellung erhält. [MessageReader](../../src/main/java/de/neitzel/archiver/archive/MessageReader.java#L252) bereitet MIME-Teile und Anhänge vor. [DocumentViews](../../src/main/java/de/neitzel/archiver/ui/DocumentViews.java#L451) übernimmt den Export in eine separate Datei.

## Betrieb und Wiederherstellung
<!-- doc: id=preview.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: VIEW-01 VIEW-02 VIEW-03 VIEW-04 VIEW-05 -->

Vergleiche bei fehlenden Bildern das Original mit der Vorschau. Platzhalter im gespeicherten Export enthalten unter Umständen keine Bilddaten. Eine fehlende Basisadresse verhindert das Auflösen relativer URLs. Bei beschädigter Kodierung oder einem abgeschnittenen Text prüfe zunächst die Originalgröße und nutze bei Bedarf einen geeigneten externen Leser.

## Verification by rule

| Regel | Umsetzung | Prüfbeleg und Grenze |
| --- | --- | --- |
| VIEW-01 | [DocumentViews](../../src/main/java/de/neitzel/archiver/ui/DocumentViews.java#L294) | **Belegt** · [DocumentOpeningTest](../../src/test/java/de/neitzel/archiver/ui/DocumentOpeningTest.java#L187) · Die Prüfung liest den Freigabestatus des Viewers aus. |
| VIEW-02 | [DocumentContent](../../src/main/java/de/neitzel/archiver/document/DocumentContent.java#L263) | **Belegt** · [DocumentContentHtmlTest](../../src/test/java/de/neitzel/archiver/document/DocumentContentHtmlTest.java#L37) · Suchtext und ursprüngliche Datei werden verglichen. |
| VIEW-03 | [PlainText](../../src/main/java/de/neitzel/archiver/document/PlainText.java#L51) | **Belegt** · [TextPreviewTest](../../src/test/java/de/neitzel/archiver/document/TextPreviewTest.java#L42) · Die Prüfung erzwingt UTF-8 bei anders kodierten Bytes. |
| VIEW-04 | [MessageReader](../../src/main/java/de/neitzel/archiver/archive/MessageReader.java#L252), [DocumentViews](../../src/main/java/de/neitzel/archiver/ui/DocumentViews.java#L451) | **Belegt** · [MessageReaderTest](../../src/test/java/de/neitzel/archiver/archive/MessageReaderTest.java#L28) · Die Prüfung vergleicht Anhang und Ursprungsdatei. |
| VIEW-05 | [DocumentViews](../../src/main/java/de/neitzel/archiver/ui/DocumentViews.java#L294), [HtmlMediaButton](../../src/main/java/de/neitzel/archiver/ui/HtmlMediaButton.java) | **Belegt** · [DocumentOpeningTest](../../src/test/java/de/neitzel/archiver/ui/DocumentOpeningTest.java#L337) (fd6f833, macOS ARM64, JavaFX 27.0.1.1, Glass Headless) · Der lokale Bildserver erhielt vor der Freigabe keine Anfrage, danach nur A. Nach dem Schließen brauchte A eine neue Freigabe. B blieb gesperrt. |

Der initiale Zustand der HTML-Ansicht ist automatisiert überprüft. Die Freigabe externer Medien lässt sich mit dem [lokalen Designer-Beispiel](../../README.md#dokument-tabs-im-intellij-designer-prüfen) getrennt prüfen.
