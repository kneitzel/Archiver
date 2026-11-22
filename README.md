# Archiver

Archiver ist eine eigenständige JavaFX-Anwendung für verzeichnisbasierte Archive. Sie öffnet Ordnerarchive, verwaltet Archiveinträge und Tags und bietet einen gemeinsamen Ablagedialog für Dateien und SingleFile-Exporte. Die [Produktspezifikation](https://gitea.neitzel.de/konrad/workspace-java/src/branch/main/docs/issues/2026-11-20-mailarchive-universelles-archiv/spec.md) beschreibt die weiteren Ausbauschritte.

## Archiv öffnen

1. Über **Archiv → Archiv öffnen …** einen vorhandenen Ordner auswählen. Ein leerer Ordner kann als neues Archiv dienen. Beim ersten beschreibbaren Öffnen legt Archiver `archiver.sqlite` an. Der Katalog speichert den Dateibestand und die Ersterfassung mit Pfaden relativ zur Archivwurzel.
2. Links einen Ordner wählen. Die Liste zeigt Dateien aus diesem Ordner und seinen Unterordnern. **Neu einlesen** erfasst Änderungen von außerhalb der App. **Volltextindex neu aufbauen** erstellt die abgeleiteten Suchdaten aus den Dateien erneut.
3. Über **Bestand → Ordnerregeln …** die lokale Beschreibung, die Dateiliste und den Mail-Typ bearbeiten. Vor dem Speichern zeigt Archiver, wie viele Dateien und Ordner neu betroffen sind. Betroffene Dateien bleiben am vorhandenen Pfad und in der Liste.
4. **Archiv → Archiv schreibgeschützt öffnen …** liest den Bestand und den vorhandenen Katalog ohne Schreibzugriff. Ein Ordner ohne Katalog lässt sich auf diesem Weg ebenfalls ansehen.

Die [lokalen KI-Ablagevorschläge](https://gitea.neitzel.de/konrad/workspace-java/src/branch/main/docs/issues/2026-11-20-mailarchive-universelles-archiv/ki-ablagevorschlaege.md) sind als zukünftiges Feature dokumentiert. Die Umsetzung ist zurückgestellt.

## Mailbestand übernehmen und abgleichen

Über **Mail → Mailkonten verwalten …** kannst du einen EML-Ordner, einen Altarchiv-Ordner mit `config.yml` und `eml/` oder ein Konto aus einer geschlossenen MailArchive-Datenbank übernehmen. Jeder Bestand erhält einen eigenen Mail-Teilbaum. Ein EML-Ordner im aktuellen Archiv kann direkt verwendet werden. Externe EMLs werden mitsamt leeren Ordnern in ein neues oder leeres Ziel kopiert. Die Quelldateien bleiben erhalten.

Archiver übernimmt bekannte Kontoeinstellungen und Abgleichdaten. Zugangsdaten gibst du beim ersten Abgleich ein oder speicherst sie über **Serververbindung …** im Systemschlüsselbund. Bei Go-Altarchiven werden Teil-Tage in der Aufbewahrungsfrist auf volle Tage aufgerundet. Wenn das Altprofil Port 143 ohne direktes TLS verwendet, verlangt Archiver STARTTLS.

Bei Übernahme am bestehenden Ort indiziert Archiver den Bestand neu. Erst danach entfernt es eine eindeutig als separater alter Volltextindex erkannte `database.search.db`. Originale, Abgleichdatenbanken und unbekannte Altdateien bleiben erhalten. Schließe das Quellprogramm vor der Übernahme. Bei einem Fehler beim Indexaufbau kann die Übernahme für denselben Altordner und Kontonamen erneut gestartet werden.

1. **Mailabgleich aktivieren** schaltet Abruf und Prüflauf für das gewählte Konto frei.
2. **Abrufen ohne Löschen** ist jederzeit nach Aktivierung möglich. **Prüflauf ohne Löschen** prüft die Zuordnungen gegen die Servernachrichten und zeigt bestätigte und übersprungene Fälle.
3. Bei positiver Aufbewahrungsfrist kannst du nach dem Prüflauf **Serverlöschungen freigeben**. Die Freigabe gilt für Konto, Verbindung und geöffneten Archivstandort. Beim erneut geöffneten Archiv beginnt der Ablauf mit deaktiviertem Abgleich.
4. **Löschlauf starten** löst den getrennten Lauf aus. Vor der Löschung werden Serveridentität, Alter und vollständige Bytegleichheit mit der lokalen EML geprüft. Die lokale EML bleibt erhalten. Du kannst die Freigabe auch widerrufen.

## Suchen, anzeigen und weiterlesen

- **Volltextsuche** durchsucht Dateinamen sowie lesbare Inhalte aus EML, HTML, Markdown, PDF und EPUB. Alle eingegebenen Suchwörter müssen im Archiveintrag vorkommen. Die Suche berücksichtigt Wortanfänge. Die Tag-Filter sind durch Kommas getrennt und alle gesetzten Tags müssen passen. **Gesamtes Archiv** erweitert die Suche über den links gewählten Ordner hinaus.
- Ein Treffer zeigt einen Textausschnitt. Über **Zur Fundstelle …** lassen sich PDF-Seiten oder EPUB-Kapitel und -Absätze einzeln öffnen. Ein Doppelklick oder die Eingabetaste öffnet den Eintrag regulär. Der **Volltextstatus** erklärt fehlenden oder eingeschränkten Text, etwa bei Scan-PDFs ohne Textschicht, geschützten EPUBs und beschädigten Dateien. Die Einträge bleiben über Dateiname und Tags auffindbar.
- Die internen Ansichten öffnen PDF und EPUB an der gespeicherten Stelle. PDF merkt sich Seite und relative Position, EPUB den sichtbaren Absatz. Archiver speichert nach einer kurzen Lesepause und beim Schließen. Ein Sprung aus der Suche allein lässt den Lesefortschritt bestehen. **Extern öffnen** übergibt die Datei an das Betriebssystem.
- Im schreibgeschützten Modus liegt der Suchindex im Arbeitsspeicher. Neue Lesepositionen liegen im lokalen Archiver-Profil. Beim beschreibbaren Öffnen derselben Archivfassung gewinnt die neuere Position für denselben Archiveintrag und Dateiinhalt. Archivkopien an anderen Orten behalten ihre eigenen lokalen Lesepositionen.

HTML und EPUB verwenden eine lokale Darstellung mit Archiver-Typografie. EPUB unterstützt lesbare EPUB-2- und EPUB-3-Kapitel und eingebettete Rasterbilder. Geschützte EPUB-Inhalte und Scan-Text ohne Textschicht sind über ihre Metadaten auffindbar. [EPUB-Spezifikation](https://www.w3.org/TR/epub-33/)

## Dateien ablegen und zuordnen

- **Archiv → Datei importieren …** und **SingleFile-Datei übernehmen …** öffnen denselben Ablagedialog. Dort wählst du den Zielordner, prüfst den endgültigen Pfad und kannst Tags oder den Dateinamen ändern. **Ablegen** kopiert die Datei. Bei Namenskollisionen bietet Archiver einen freien Namen wie `Rechnung (2).pdf` an.
- **Bestand → Verschieben oder umbenennen …** behält Identität und Metadaten. **Kopie ablegen …** legt eine eigene Datei an. Tags aus der Quelle werden bei Kopie und Neuimport nicht übernommen.
- **Neu einlesen** erkennt eine externe Verschiebung automatisch, wenn der alte Pfad fehlt und genau eine neue bytegleiche Datei zuordenbar ist. Mehrdeutige Verschiebungen und geänderte Inhalte stehen unter **Bestand → Frühere Archiveinträge zuordnen …**. Tags und Leseposition lassen sich einzeln zuordnen. Bei geändertem Inhalt prüft die Leseansicht beim Öffnen, ob dieselbe Stelle eindeutig zu finden ist.

### Namensregeln bearbeiten

**Bestand → Namensregeln …** bearbeitet das Feld `namingRules` der `.config` für den gewählten Ordner. Ein leeres Editorfeld erbt die wirksamen Regeln des Elternordners. `null` oder `[]` schaltet sie ab. Eine eigene Liste ersetzt die geerbte Liste.

```json
[
  {
    "pattern": "Rechnung-(?<jahr>[0-9]{4})-(?<nummer>[0-9]+)",
    "name": "${jahr}_Rechnung_${nummer}",
    "folder": "${jahr}"
  }
]
```

Archiver prüft das ursprüngliche `Rechnung-2026-4711.pdf` ohne Endung gegen die Regeln in der angegebenen Reihenfolge. Die erste passende Regel kann einmal einen vorhandenen Unterordner wie `2026` vorschlagen. Der endgültige Ordner bestimmt den Namensvorschlag. Die Endung bleibt erhalten. Du kannst den Unterordnervorschlag im Dialog abschalten und einen Dateinamen selbst eingeben.

## Ordnerregeln

Archiver liest eine UTF-8-JSON-Datei namens `.config` direkt im jeweiligen Ordner.

```json
{
  "type": "general",
  "description": "Rechnungen und Belege",
  "base": "none",
  "add": ["pdf", "md"],
  "remove": []
}
```

- `base` ist `inherit`, `all` oder `none`. An der Wurzel erlaubt die Ausgangsliste standardmäßig alle Endungen. Unterordner erben standardmäßig die wirksame Liste des Elternordners.
- `add` und `remove` enthalten Dateiendungen. Groß- und Kleinschreibung sowie ein führender Punkt sind beim Einlesen unerheblich. Wenn dieselbe Endung in beiden Listen steht, greift `remove`.
- `type: "mail"` beginnt einen Mail-Teilbaum. In diesem Teilbaum kann die wirksame Dateiliste höchstens EML enthalten. `type: "general"` in einem Nachkommen hebt diese Grenze nicht auf.
- Die Beschreibung gilt für den Ordner, in dem sie steht. Zusätzliche JSON-Felder bleiben beim Bearbeiten im Dialog erhalten.

## Bauen und starten

Mit einem vollständigen JDK 25 auf dem Zielbetriebssystem bauen. Das Projekt nutzt `de.neitzel.lib:fx:1.0.2-SNAPSHOT`. Falls es lokal noch fehlt, im benachbarten NeitzelLib-Checkout einmal `./mvnw -pl fx -am install` ausführen. Unter Windows ist der Maven-Wrapper als `mvnw.cmd` verfügbar.

```sh
./mvnw verify
./mvnw javafx:run
```

Der Build erzeugt ein startfähiges Desktop-Image unter `target/app`. Auf macOS heißt es `Archiver.app`. Der Starter akzeptiert optional den Pfad eines Archivverzeichnisses, zusammen mit `--read-only` für schreibgeschütztes Öffnen. `-Djpackage.skip=true` überspringt das Paketieren.

Ein SingleFile-Export kann auch beim Start übergeben werden. Ohne angegebenes Archiv fragt Archiver nach dem Archivordner.

```sh
Archiver --singlefile /Pfad/Seite.html /Pfad/Archiv
```
