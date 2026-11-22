# Archiver

Archiver ist eine eigenständige JavaFX-Anwendung für verzeichnisbasierte Archive. Sie öffnet Ordnerarchive, verwaltet Archiveinträge und Tags und bietet einen gemeinsamen Ablagedialog für Dateien und SingleFile-Exporte. Die [Produktspezifikation](https://gitea.neitzel.de/konrad/workspace-java/src/branch/main/docs/issues/2026-11-20-mailarchive-universelles-archiv/spec.md) beschreibt die weiteren Ausbauschritte.

## Archiv öffnen

1. Über **Archiv → Archiv öffnen …** einen vorhandenen Ordner auswählen. Ein leerer Ordner kann als neues Archiv dienen. Beim ersten beschreibbaren Öffnen legt Archiver `archiver.sqlite` an. Der Katalog speichert den Dateibestand und die Ersterfassung mit Pfaden relativ zur Archivwurzel.
   Bei bestehenden Archiven zeigt Archiver zuerst den gespeicherten Katalog mit dem Ordnerbaum. Danach liest es die Ordnerregeln und Dateien ein, gleicht den Bestand ab, aktualisiert den Volltextindex und prüft auf lokale Mail-Altarchive. Die Statusleiste zeigt die laufende Phase und die Zähler für Ordner und Dateien. Der Serverabruf wird über die Mailkonten separat gestartet.
2. Links einen Ordner doppelklicken oder im Kontextmenü **Öffnen** wählen. **In neuem Tab öffnen** behält die bisherige Liste mit ihren Filtern. Die lokale Symbolleiste schaltet zwischen **Ordner anzeigen** (direkte Unterordner und Dateien) und **Dateien rekursiv anzeigen** um. Die NeitzelLib DataGrid gruppiert die aktuelle Seite, zum Beispiel nach Ordner oder Dateityp. **Neu einlesen** erfasst Änderungen von außerhalb der App. **Volltextindex neu aufbauen** erstellt die abgeleiteten Suchdaten aus den Dateien erneut.
3. Über **Bestand → Ordnerregeln …** die lokale Beschreibung, die Dateiliste und den Mail-Typ bearbeiten. Vor dem Speichern zeigt Archiver, wie viele Dateien und Ordner neu betroffen sind. Betroffene Dateien bleiben am vorhandenen Pfad und in der Liste.
4. **Archiv → Archiv schreibgeschützt öffnen …** liest den Bestand und den vorhandenen Katalog ohne Schreibzugriff. Ein Ordner ohne Katalog lässt sich auf diesem Weg ebenfalls ansehen.

Unter **Archiv → Zuletzt geöffnet** stehen die letzten zehn erfolgreich geöffneten Archive. Beim Start ohne Archivargument öffnet Archiver den jüngsten Eintrag im gespeicherten Öffnungsmodus, sofern der Ordner verfügbar ist. Unter macOS liegen die Benutzereinstellungen in `~/Library/Application Support/Archiver/config.json`.

Die [lokalen KI-Ablagevorschläge](https://gitea.neitzel.de/konrad/workspace-java/src/branch/main/docs/issues/2026-11-20-mailarchive-universelles-archiv/ki-ablagevorschlaege.md) sind als zukünftiges Feature dokumentiert. Die Umsetzung ist zurückgestellt.

## Mailbestand übernehmen und abgleichen

Kopiere den Altarchiv-Ordner mitsamt EML-Dateien und geschlossener MailArchive-Datenbank in das Archiver-Archiv. Beim beschreibbaren Öffnen, unter **Archiv → Neu einlesen** und beim Neuaufbau des Volltextindexes fragt Archiver, ob es erkannte Mailkonten übernehmen soll. Dazu gehören MailArchive-Datenbanken mit lokal zuordenbarem EML-Ordner und Altarchive mit `config.yml` und `eml/`. **Später** verschiebt die Frage bis zum nächsten Öffnen. Lose EML-Dateien sind über die normale Archivsuche auffindbar.

Bestätigte Konten erscheinen unter **Mail → Mailkonten verwalten …**. Hat derselbe Ordner bereits ein lokales Konto ohne Serververbindung, ergänzt Archiver dieses Konto. Bei einer kopierten MailArchive-Datenbank ordnet Archiver den alten Pfad anhand der mitkopierten Ordnerstruktur zu. Der kopierte Ordner sollte dafür seinen bisherigen Namen behalten.

Archiver übernimmt bekannte Kontoeinstellungen und Abgleichdaten. Zugangsdaten gibst du beim ersten Abgleich ein oder speicherst sie über **Serververbindung …** im Systemschlüsselbund. Bei Go-Altarchiven werden Teil-Tage in der Aufbewahrungsfrist auf volle Tage aufgerundet. Wenn das Altprofil Port 143 ohne direktes TLS verwendet, verlangt Archiver STARTTLS.

Beim Altarchiv mit separatem Suchindex indiziert Archiver den Bestand neu. Erst danach entfernt es eine eindeutig als alter Volltextindex erkannte `database.search.db`. Originale, Abgleichdatenbanken und unbekannte Altdateien bleiben erhalten. Bei einem Fehler beim Indexaufbau bietet der nächste Scan die Übernahme erneut an.

1. **Mailabgleich aktivieren** schaltet Abruf und Prüflauf für das gewählte Konto frei.
2. **Abrufen ohne Löschen** ist jederzeit nach Aktivierung möglich. **Prüflauf ohne Löschen** prüft die Zuordnungen gegen die Servernachrichten und zeigt bestätigte und übersprungene Fälle.
3. Bei positiver Aufbewahrungsfrist kannst du **Serverlöschungen freigeben** wählen. Falls noch ein Prüflauf fehlt, führt die Schaltfläche zuerst durch einen Prüflauf ohne Löschen. Anschließend bestätigst du die Freigabe separat. Sie gilt für Konto, Verbindung und geöffneten Archivstandort. Beim erneut geöffneten Archiv beginnt der Ablauf mit deaktiviertem Abgleich.
4. **Löschlauf starten** löst den getrennten Lauf aus. Vor der Löschung werden Serveridentität, Alter und vollständige Bytegleichheit mit der lokalen EML geprüft. Die lokale EML bleibt erhalten. Du kannst die Freigabe auch widerrufen.

## Suchen, anzeigen und weiterlesen

- **Bearbeiten → Suchen …** öffnet die Suchleiste im Inhalts-Tab, auch im abgedockten Fenster. Der Kurzbefehl ist **⌘F** beziehungsweise **Strg+F**. Ein Suchbegriff oder Tag-Filter schaltet auf die rekursive Dateiansicht um. **Gesamtes Archiv** erweitert den Suchbereich. **×** oder **Esc** schließt die Leiste, leert die Filter und stellt die vorige Ansicht wieder her. Die Volltextsuche berücksichtigt Wortanfänge in Dateinamen und lesbaren Inhalten. Alle Suchwörter und alle durch Kommas getrennten Tags müssen passen.
- Eine geöffnete E-Mail erscheint als Tab im Hauptfenster. Ziehe den Tab aus dem Hauptfenster, um die Nachricht in einem eigenen Fenster zu lesen. Du kannst den Tab in die Hauptanwendung zurückziehen. Über **Archiv → Archivübersicht anzeigen** erreichst du die Dateiliste.
- Unter dem geöffneten Dokument zeigen **Tags** und **Datei** die Stichwörter und den Dateistatus. Die Tag-Eingabe schlägt bekannte Tags aus dem Archiv vor. Das × entfernt den betreffenden Tag vom Dokument.
- Die Spalte **Betreff / Textausschnitt** zeigt bei E-Mails den Betreff, solange kein Suchausschnitt vorliegt. **Formatregel** zeigt, ob die Dateiendung nach den wirksamen Ordnerregeln erlaubt ist.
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
- `hiddenFiles` enthält einen Java-RegEx für vollständige Dateinamen. Die **Ordnerkonfiguration** im Baum bearbeitet ihn. Er gilt zusätzlich zu den Ausdrücken der Elternordner und zu **Archiv → Einstellungen → Versteckte Dateien**. Dort ist `\.DS_Store` vorgegeben. Ein leeres Feld deaktiviert den jeweiligen Ausdruck. Ausgeblendete Dateien bleiben im Katalog.

## Bauen und starten

Mit einem vollständigen JDK 25 auf dem Zielbetriebssystem bauen. Das Projekt nutzt `de.neitzel.lib:fx:1.0.2-SNAPSHOT` mit `AutoCompleteTextField` und `TagChip`. Den passenden NeitzelLib-Stand mit `./mvnw -pl fx -am install` in dasselbe lokale Maven-Repository bauen, das Archiver verwendet. Unter Windows ist der Maven-Wrapper als `mvnw.cmd` verfügbar.

```sh
./mvnw verify
./mvnw javafx:run
```

Der Build erzeugt ein startfähiges Desktop-Image unter `target/app`. Auf macOS heißt es `Archiver.app`. Der Starter akzeptiert optional den Pfad eines Archivverzeichnisses, zusammen mit `--read-only` für schreibgeschütztes Öffnen. `-Djpackage.skip=true` überspringt das Paketieren.

Ein SingleFile-Export kann auch beim Start übergeben werden. Ohne angegebenes Archiv fragt Archiver nach dem Archivordner.

```sh
Archiver --singlefile /Pfad/Seite.html /Pfad/Archiv
```
