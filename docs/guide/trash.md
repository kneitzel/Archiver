# Papierkorb und Wiederanlauf

[Handbuch](../README.md) · [Regeln](#functional-specification) · [Nachweise](#verification-by-rule)

## Anleitung
<!-- doc: id=trash.task kind=task audience=user -->
<!-- relates: TRASH-01 TRASH-02 TRASH-03 TRASH-04 -->

**Eine Löschung sicher rückgängig machen**

1. Probiere **Löschen …** an einer markierten Testdatei aus. Öffne den Papierkorb unten rechts und prüfe ursprünglichen Ort und Löschzeit. Die untere Liste dient der Vorschau.

2. Wähle den Eintrag oben und **Wiederherstellen …**. Prüfe den freien Namen, wenn der alte Pfad bereits wieder belegt ist. Kontrolliere anschließend den Inhalt und die Tags.

3. Zum Suchen ohne Wiederherstellung aktiviere **Gelöschte Dateien einbeziehen**. **Endgültig löschen …** betrifft die gewählten Einträge samt Unterordnern. **Papierkorb leeren …** erfasst den gesamten Papierkorb. Beide Aktionen sind endgültig.

## Functional specification

| ID | Ausgangslage und Handlung | Erwartetes Ergebnis |
| --- | --- | --- |
| TRASH-01 | Gleichnamige Dokumente werden entfernt und das Archiv erneut geöffnet. | Dokumente bleiben getrennt. Die normale Suche schließt sie aus, die erweiterte Suche kann sie finden. |
| TRASH-02 | Beim Wiederherstellen eines Ordners besteht ein Namenskonflikt. | Vorhandene Dateien bleiben erhalten. Ein freies Ziel nimmt auch leere Unterordner auf. |
| TRASH-03 | Eine endgültige Löschung kann nicht abgeschlossen werden. | Der Fehler bleibt sichtbar und die Wiederholung erzeugt keine doppelten Operationen. |
| TRASH-04 | Eine Papierkorboperation wartet beim Start auf Abschluss. | Ein beschreibbarer Neustart kann den Übergang zu Ende führen. |

## Aufbau
<!-- doc: id=trash.implementation kind=implementation audience=developer -->
<!-- relates: TRASH-01 TRASH-02 TRASH-03 TRASH-04 -->

[TrashStore](../../src/main/java/de/neitzel/archiver/core/TrashStore.java#L185) trennt Löschvorgänge über eigene IDs unter `.Trash`. Katalog und Suchdaten bleiben für die Wiederherstellung verfügbar. [TrashStore](../../src/main/java/de/neitzel/archiver/core/TrashStore.java#L376) liest das Journal vor dem normalen Betrieb. Gelöschte Mailkonten bleiben ausgeblendet. Nach der Wiederherstellung muss der Abgleich wieder freigegeben werden.

## Betrieb und Wiederherstellung
<!-- doc: id=trash.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: TRASH-01 TRASH-02 TRASH-03 TRASH-04 -->

Nach einem Abbruch sichere die geschlossene Archivwurzel einschließlich versteckter Dateien. Öffne eine vollständige Arbeitskopie beschreibbar, um offene Operationen abzuschließen. Beachte, dass damit auch bestätigte endgültige Löschungen erneut versucht werden. Kontrolliere die Fehlerliste und vergleiche Ziel, Originalpfad und Inhalte. Ändere `.Trash` und Journal niemals unabhängig voneinander.

## Verification by rule

| Regel | Umsetzung | Prüfbeleg und Grenze |
| --- | --- | --- |
| TRASH-01 | [TrashStore](../../src/main/java/de/neitzel/archiver/core/TrashStore.java#L150), [TrashStore](../../src/main/java/de/neitzel/archiver/core/TrashStore.java#L185) | **Belegt** · [TrashStoreTest](../../src/test/java/de/neitzel/archiver/core/TrashStoreTest.java#L48) · Die Prüfung umfasst ursprüngliche Pfade, Tags, Leseposition und Suchtreffer. |
| TRASH-02 | [TrashStore](../../src/main/java/de/neitzel/archiver/core/TrashStore.java#L274) | **Belegt** · [TrashStoreTest](../../src/test/java/de/neitzel/archiver/core/TrashStoreTest.java#L96) · Der Test berücksichtigt den vollständigen Teilbaum. |
| TRASH-03 | [TrashStore](../../src/main/java/de/neitzel/archiver/core/TrashStore.java#L333), [TrashStore](../../src/main/java/de/neitzel/archiver/core/TrashStore.java#L376) | **Belegt** · [TrashStoreTest](../../src/test/java/de/neitzel/archiver/core/TrashStoreTest.java#L221) · Eine simulierte Störung prüft Fehlerzustand und erneuten Versuch. |
| TRASH-04 | [TrashStore](../../src/main/java/de/neitzel/archiver/core/TrashStore.java#L376) | **Belegt** · [TrashStoreTest](../../src/test/java/de/neitzel/archiver/core/TrashStoreTest.java#L166), [TrashStoreTest](../../src/test/java/de/neitzel/archiver/core/TrashStoreTest.java#L195) · Die Tests decken unterbrochene Verschiebung, Wiederherstellung und endgültiges Löschen ab. |

Die Tests erzeugen unterbrochene Operationen vor und nach dem Umbenennen. Eine defekte Archivdatenbank erfordert eine unabhängige Sicherung.
