# Archiver · Spezifikation

[Benutzerhandbuch](USER_GUIDE.md) · [Betrieb und Fehlerbehebung](OPERATIONS.md) · [Entwicklung](DEVELOPMENT.md) · [Prüfbewertung](VERIFICATION.md) · [Übersicht](README.md)

Die Kennungen verbinden das erwartete Verhalten mit den zugehörigen Prüfungen.

## Inhalt

[Architekturentscheidungen](#architecture-decisions) · [Anforderungen](#functional-specification)

- [Archivfenster und Erfassung](#start)
- [Ordnergrenzen und Sichtbarkeit](#rules)
- [Import und SingleFile](#import)
- [Identität, Tags und Dateiaktionen](#identity)
- [Papierkorb und Wiederanlauf](#trash)
- [Suche, Filter und Anzeigeprofile](#search)
- [Lesen und Navigieren](#reading)
- [Text, HTML und Anhänge](#preview)
- [Lokale Mailkonten und Serverabgleich](#mail)
- [Aufbewahrung und Serverlöschung](#retention)
- [Designer und Buildinformationen](#preview-tools)

## Architecture decisions

| Entscheidung | Grund | Folge |
| --- | --- | --- |
| Dateibaum und lokaler SQLite-Katalog | Vorhandene Ordner sollen direkt lesbar sein. | Schreibgeschütztes Öffnen darf keine Datenbank anlegen. Ein schreibender Zugriff prüft den vorhandenen Katalog. |
| Metadaten je Ablageeintrag | Gleiche Inhalte haben je nach Ablage unterschiedliche Bedeutung. | Tags und Lesepositionen werden je Eintrag geführt. |
| Getrennter Mailabgleich | Eine lokale Archivierung soll ohne dauerhaften Serverzugriff möglich sein. | Serverzugriffe und Löschungen brauchen ein eingerichtetes Konto und eigene Prüfungen. |

## Functional specification

### Start

**Archivfenster und Erfassung**

Eine Ablage bleibt ein normaler Ordner. Der Benutzer entscheidet beim Öffnen, ob der Katalog gepflegt werden darf. Bereits sichtbare Dokumente sollen während der Erfassung lesbar bleiben.

| ID | Ausgangslage und Handlung | Erwartetes Ergebnis |
| --- | --- | --- |
| OPEN-01 | Ein Ordner ohne Katalog wird schreibgeschützt eingelesen. | Dateien sind sichtbar und es entsteht kein `archiver.sqlite`. |
| OPEN-02 | Die Erfassung ist noch unterbrochen und ein sichtbares Dokument wird vorab geöffnet. | Die Vorschau lässt sich lesen. Die provisorische Zeile sperrt die Tag-Bearbeitung. |
| OPEN-03 | Ein erfolgreicher Zugriff wird als zuletzt verwendetes Archiv gespeichert. | Der erneute Zugriff über die Historie kennt den Öffnungsmodus. |
| OPEN-04 | Eine ungültige Konfiguration oder ein fremder Datenbankinhalt wird erkannt. | Die vorhandenen Daten werden bei der Ablehnung nicht überschrieben. |

### Rules

**Ordnergrenzen und Sichtbarkeit**

Eine Ablage soll nur die vorgesehenen Dateien zeigen. Die Ordnerregeln bestimmen, was zur Erfassung gehört und welche Pfade außerhalb des Archivs bleiben.

| ID | Ausgangslage und Handlung | Erwartetes Ergebnis |
| --- | --- | --- |
| FOLDER-01 | Ein allgemeiner Unterordner innerhalb eines Mail-Teilbaums setzt die Liste zurück. | Die EML-Grenze bleibt wirksam. Vorhandene Verstöße bleiben sichtbar. |
| FOLDER-02 | Globale und geerbte Ausdrücke blenden Dateinamen aus. | Die sichtbare Auswahl schrumpft, die Katalogeinträge bleiben erhalten. |

### Import

**Import und SingleFile**

Beim Import soll eine Quelle am gewählten Ort wiederauffindbar sein. Für gespeicherte Webseiten gehört dazu die Erkennung der SingleFile-Metadaten.

| ID | Ausgangslage und Handlung | Erwartetes Ergebnis |
| --- | --- | --- |
| IMPORT-01 | Eine Namensregel trifft zu und nach der Vorschau ändert sich das Ziel. | Der Name wird am endgültigen Ort vorgeschlagen. Ungültige Änderungen werden bei der Ablage abgewiesen. |
| IMPORT-02 | Eine Quelle fällt während des Schreibauftrags aus. | Der Entwurf kann nach Behebung des Fehlers erneut verwendet werden. |
| IMPORT-03 | Ein SingleFile-Export wird beim Programmstart übergeben. | Die Anwendung öffnet das gemeinsame Importformular für die HTML-Datei. |

### Identity

**Identität, Tags und Dateiaktionen**

Für die Ablage zählt das konkrete Dokument. Inhaltlich gleiche Kopien können verschiedene Tags und Lesepositionen haben. Dateiaktionen müssen diese Zuordnung berücksichtigen.

| ID | Ausgangslage und Handlung | Erwartetes Ergebnis |
| --- | --- | --- |
| ENTRY-01 | Ein bekanntes Dokument wird verschoben, danach entsteht eine Kopie. | Die Verschiebung bewahrt die Identität. Die Kopie erhält eine eigene Zuordnung. |
| ENTRY-02 | Zwei neue Dateien könnten ein früherer Eintrag sein. | Die frühere Zuordnung wartet auf eine ausdrückliche Auswahl. |
| ENTRY-03 | Bei zwei ausgewählten Dateien ist das zweite Ziel belegt. | Auch die erste Datei bleibt am Ausgangsort. |
| ENTRY-04 | Eine Datei erhält direkt in der Liste Tags. | Die Änderung lässt sich anschließend aus dem Archiv lesen. |
| ENTRY-05 | In der Tabelle sind mehrere Zeilen markiert. | Einzeldateiaktionen sind gesperrt. Die Anzeige nennt die Anzahl der markierten Zeilen. |
| ENTRY-06 | Während der Ausführung schlägt die Aktualisierung des Suchindex fehl. | Datei, Pfad, Katalog und bisheriger Suchtreffer bleiben im geprüften Fehlerfall konsistent. |

### Trash

**Papierkorb und Wiederanlauf**

Eine Löschung im Archiv muss nachvollziehbar und die Rückkehr zur Ablage kontrollierbar sein. Nach einer Unterbrechung müssen Datei und Katalog wieder zusammenpassen.

| ID | Ausgangslage und Handlung | Erwartetes Ergebnis |
| --- | --- | --- |
| TRASH-01 | Gleichnamige Dokumente werden entfernt und das Archiv erneut geöffnet. | Dokumente bleiben getrennt. Die normale Suche schließt sie aus, die erweiterte Suche kann sie finden. |
| TRASH-02 | Beim Wiederherstellen eines Ordners besteht ein Namenskonflikt. | Vorhandene Dateien bleiben erhalten. Ein freies Ziel nimmt auch leere Unterordner auf. |
| TRASH-03 | Eine endgültige Löschung kann nicht abgeschlossen werden. | Der Fehler bleibt sichtbar und die Wiederholung erzeugt keine doppelten Operationen. |
| TRASH-04 | Eine Papierkorboperation wartet beim Start auf Abschluss. | Ein beschreibbarer Neustart kann den Übergang zu Ende führen. |

### Search

**Suche, Filter und Anzeigeprofile**

Benutzer grenzen den Bestand mit Text und Filtern ein. Ein Anzeigeprofil hilft, eine häufig benötigte Sicht erneut aufzurufen.

| ID | Ausgangslage und Handlung | Erwartetes Ergebnis |
| --- | --- | --- |
| FIND-01 | Ein lesbares EPUB und ein beschädigtes PDF werden erfasst. | Die EPUB-Fundstelle verweist auf einen Absatz. Das PDF meldet die eingeschränkte Lesbarkeit. |
| FIND-02 | Ein benanntes Profil wird aus einer weiteren Benutzersicht geöffnet. | Es gehört zum Archiv. Schreibgeschütztes Öffnen erlaubt keine bleibende Profiländerung. |
| FIND-03 | Numerische Sortierung ist aktiv und die Dateinamen enthalten mehrere Zahlen. | Nur der letzte Zähler vor der Endung erhält die numerische Ordnung. |

### Reading

**Lesen und Navigieren**

Beim Wechsel zwischen Dokumenten soll der Leser die Orientierung behalten. Die Navigation muss die passende Fassung und Lesestelle berücksichtigen.

| ID | Ausgangslage und Handlung | Erwartetes Ergebnis |
| --- | --- | --- |
| READ-01 | Eine neuere Leseposition stammt aus einer schreibgeschützten Sitzung. | Beim erneuten beschreibbaren Öffnen derselben Fassung gewinnt die neuere lokale Position. |
| READ-02 | Eine veränderte Ausgabe enthält die frühere Textstelle mehrfach. | Es wird keine beliebige Fundstelle als eindeutig übernommen. |
| READ-03 | Eine Datei wird unter Beibehaltung der Identität umbenannt. | Die Größeneinstellung bleibt für denselben Inhalt abrufbar. |

### Preview

**Text, HTML und Anhänge**

Die Vorschau macht unterschiedliche Inhalte im Archiv lesbar. Das Öffnen eines Anhangs oder der Wechsel in eine andere Anwendung ist eine eigene Entscheidung.

| ID | Ausgangslage und Handlung | Erwartetes Ergebnis |
| --- | --- | --- |
| VIEW-01 | Eine HTML-Datei wird in einem Dokument-Tab geöffnet. | Der Viewer startet mit gesperrten externen Bildern. |
| VIEW-02 | Gespeichertes HTML enthält Skripttext und einen Artikel. | Der Artikel gelangt in den Suchtext. Verborgener Skripttext bleibt außen vor und die Datei unverändert. |
| VIEW-03 | Für eine TXT-Datei wird eine unpassende Kodierung erzwungen. | Ungültige Bytefolgen können als Ersetzungen kenntlich werden. |
| VIEW-04 | Eine Nachricht mit mehreren MIME-Teilen wird gelesen und ein Anhang exportiert. | Der extrahierte Inhalt liegt separat vor. Die EML bleibt unverändert. |
| VIEW-05 | Ein HTML-Tab erhält die Freigabe für externe Bilder. | Die Freigabe gilt nur für den gewählten Tab und endet mit ihm. |

### Mail

**Lokale Mailkonten und Serverabgleich**

Die Ablage kann Nachrichten aus eingerichteten Postfächern übernehmen. Konten, Ordner und bereits übernommene Nachrichten müssen beim erneuten Abgleich unterscheidbar bleiben.

| ID | Ausgangslage und Handlung | Erwartetes Ergebnis |
| --- | --- | --- |
| MAIL-01 | Ein leeres und ein vorhandenes EML-Verzeichnis werden als getrennte Konten eingerichtet. | Beide lassen sich lokal nutzen. Überlappende Kontowurzeln werden abgelehnt. |
| MAIL-02 | Beim IMAP-Abruf fällt eine Nachricht nach einer erfolgreichen Übertragung aus. | Der erste Download bleibt durchsuchbar. Die unvollständige EML wird nicht veröffentlicht. |
| MAIL-03 | Eine Auswahl enthält den Vorfahren einer noch gebundenen E-Mail. | Die Bindung verhindert das gemeinsame Verschieben oder Löschen. |
| MAIL-04 | Ein lokales Mailkonto wird in den Papierkorb gelegt und wiederhergestellt. | Das Konto verschwindet vorübergehend aus der Liste und behält sein Profil. |
| MAIL-05 | Die aktive Verbindung wechselt von aktiviert zu geprüft und anschließend freigegeben. | Die Schaltflächen erlauben den Löschlauf erst nach der Freigabe. |

### Retention

**Aufbewahrung und Serverlöschung**

Eine lokale Kopie und das Original beim Anbieter haben unterschiedliche Lebenszyklen. Vor einer Serverlöschung ist zu prüfen, ob alle Aufbewahrungsbedingungen erfüllt sind.

| ID | Ausgangslage und Handlung | Erwartetes Ergebnis |
| --- | --- | --- |
| KEEP-01 | Ein Archiv mit früherer Bindung wird wieder geöffnet. | Ein Löschversuch ohne neue Freigabe scheitert. |
| KEEP-02 | Lokale EML-Bytes wurden bei gleicher Größe und Zeit verändert. | Die IMAP-Nachricht bleibt erhalten. |
| KEEP-03 | Der Server unterstützt nur ein breites EXPUNGE oder die UID-Gültigkeit wechselt. | Die betroffenen Nachrichten werden nicht pauschal gelöscht. |
| KEEP-04 | Nach einer JMAP-Löschung geht die Bestätigung verloren. | Der nächste Abgleich kann den aktualisierten Zustand verarbeiten und lokale Kopien beibehalten. |
| KEEP-05 | Der Archivstandort wechselt nach dem Einrichten eines Kontos. | Die bisherige Serverfreigabe darf am neuen Ort nicht ungeprüft weitergelten. |

### Preview-tools

**Designer und Buildinformationen**

Wer die Oberfläche bearbeitet oder einen Fehler meldet, braucht die passende Werkzeugkonfiguration und die eindeutige Version der laufenden Anwendung.

| ID | Ausgangslage und Handlung | Erwartetes Ergebnis |
| --- | --- | --- |
| TOOLS-01 | Die importierte Beispieldatei kollidiert mit einem vorhandenen Namen. | Die Übernahme ändert den gebundenen Entwurf. Beim Schließen wird das temporäre Beispiel entfernt. |
| TOOLS-02 | Die Dokumentvorschau wechselt den Inhalt und wird geschlossen. | Tag-Quellen und Viewer werden beim Schließen freigegeben. |
| TOOLS-03 | Das Infofenster wird ohne geöffnetes Archiv aufgerufen. | Lizenztext und gruppierte Projektmodule können angezeigt werden. |
