# Cashonaut

Cashonaut ist eine deutschsprachige Desktop-Anwendung für Homebanking mit Java und Swing. Du kannst Umsätze mehrerer Konten über FinTS/HBCI abrufen, ältere Buchungen aus CSV-Dateien ergänzen und deine Kontohistorie in einer lokalen Excel-Arbeitsmappe durchsuchen. Mit Geldtöpfen planst du Rücklagen direkt auf dem Konto. Belege lassen sich mit der passenden Buchung verknüpfen und von dort wieder öffnen.

[Schnellstart](#schnellstart) · [Bankzugänge](#bankzugänge-und-konten) · [Buchungsliste](#buchungsliste-und-suche) · [CSV-Import](#csv-import) · [Geldtöpfe](#geldtöpfe) · [Belege](#belege) · [Datenablage](#datenablage-und-sicherungen)

## Schnellstart

Zum Bauen brauchst du ein **JDK ab Version 21** und **Apache Maven**. Zum Starten benötigst du eine grafische Desktop-Umgebung. Führe die Befehle im Projektverzeichnis aus.

```sh
mvn package
java -jar target/cashonaut-1.0.0.jar
```

`mvn package` führt die Tests aus und legt die Laufzeitbibliotheken in `target/lib/` ab. Wenn du die JAR-Datei verschiebst, nimm den Ordner `lib/` mit und lege ihn direkt neben die JAR-Datei.

Für den direkten Start aus dem Quellcode genügt `mvn compile exec:java`. Mit `mvn test` führst du die Tests ohne grafische Oberfläche aus.

### Das erste Konto einrichten

1. Öffne **Bankzugänge …** und lege einen Zugang mit Bezeichnung, BLZ oder BIC und Benutzerkennung an. Ergänze bei Bedarf eine abweichende Kunden-ID und das TAN-Medium.
2. Wähle das von deiner Bank unterstützte Umsatzformat **camt** oder **MT940**.
3. Klicke auf **Konten ermitteln …** und folge den PIN- und TAN-Abfragen.
4. Aktiviere die gewünschten Konten mit **Konto aktiv** und klicke auf **Speichern**.
5. Öffne den Reiter eines Kontos und wähle **Konto abrufen**. Mit **Alle abrufen** aktualisierst du alle aktiven Konten.

## Bankzugänge und Konten

- **Mehrere Bankzugänge** verwaltest du in einem Archiv. Jeder aktive Kontoreiter kann einen eigenen Namen und eine eigene Farbe erhalten. Deaktivierte Konten bleiben samt Historie im Archiv.
- **TAN-Verfahren und TAN-Medium** wählst du bei Bedarf während des Bankdialogs aus. Ein häufig verwendetes TAN-Medium kannst du beim Zugang hinterlegen.
- **Gebuchte und vorgemerkte Umsätze** sind getrennt erkennbar. Vormerkungen stehen grau am Anfang der Liste. Liefert die Bank einen unvollständigen Vormerkungsbericht, behält Cashonaut die bisherigen Vormerkungen bei.
- **Buchungssaldo und Stand** erscheinen über der Tabelle, wenn die Bank einen verwertbaren Abschlusssaldo liefert. Beim erneuten Abruf gleicht Cashonaut Überschneidungen mit der gespeicherten Historie ab.

## Buchungsliste und Suche

Das Feld **Filter** reagiert beim Tippen. Leerzeichen, Tabulatoren und andere Leerraumzeichen trennen die Suchbegriffe. Alle Begriffe müssen in derselben Buchung vorkommen, dürfen aber auf unterschiedliche Spalten verteilt sein. Die Suche findet auch Wortteile, ignoriert Groß- und Kleinschreibung und berücksichtigt ausgeblendete Felder.

| Eingabe | Ergebnis |
| --- | --- |
| `bäck frühstück` | Beide Wortteile kommen vor, etwa in Gegenpartei und Verwendungszweck. |
| `10,40`, `10.4`, `10,40€` oder `10.40EUR` | In einem Betragsfeld stehen 10,40 in beliebiger Buchungsrichtung. |
| `laden -10,40` | Der Text enthält „laden“ und ein Betragsfeld hat den Wert −10,40. |
| `+10` | Ein Betragsfeld hat den positiven Wert 10,00. |

Zahlen sucht Cashonaut zusätzlich zum Text auch in Betragsfeldern wie Betrag, Topfbetrag, Gebühr und Saldo. Beim Leeren des Filters bleibt die ausgewählte Buchung markiert und wird in den sichtbaren Bereich gescrollt.

Unter **Programmeinstellungen → Buchungstabelle** legst du für alle Konten die Reihenfolge, Sichtbarkeit, den Schriftstil und die Schattierung der Spalten fest. Du kannst Text auch grau darstellen. Zusätzliche Bankfelder stehen zur Auswahl, sobald sie im Archiv vorkommen. Cashonaut merkt sich Spaltenbreiten sowie Größe und Position von Fenstern.

## CSV-Import

Wenn deine Bank über FinTS nur einen Teil der Historie bereitstellt, kannst du ältere Umsätze aus einem CSV-Export in dasselbe Konto übernehmen.

### Ein eigenes Importprofil anlegen

1. Öffne **Programmeinstellungen → CSV-Importprofile → Aus CSV anlegen …** und wähle eine Beispieldatei.
2. Prüfe die Vorschläge für Zeichensatz, Spaltentrenner, Textbegrenzung, Kopfzeile, Datenbeginn, Datumsformat, Dezimaltrenner und Reihenfolge der Buchungen.
3. Ordne die Spalten anhand der Vorschau zu. **Buchungsdatum** und **Betrag** sind Pflichtfelder. Weitere Spalten kannst du als zusätzliche Bankfelder übernehmen oder ignorieren.
4. Vergib einen Profilnamen. **Bestätige sowohl den Profildialog als auch die Programmeinstellungen mit OK**, damit das Profil dauerhaft gespeichert wird.

Enthält der Export getrennte Spalten für Zahler und Empfänger, wähle **Zahler bei Eingang** und **Empfänger bei Ausgang**. Cashonaut bestimmt die Gegenpartei dann anhand des Vorzeichens. Deine Profile kannst du kontoübergreifend verwenden, bearbeiten, duplizieren und löschen.

### Umsätze prüfen und übernehmen

Wähle im gewünschten Kontoreiter **CSV importieren …**. Cashonaut schlägt anhand der Kopfzeile ein gespeichertes Profil vor. Nach der Profilauswahl zeigt die Vorschau die Buchungen und die Anzahl der Treffer je Prüfstatus.

| Prüfstatus | Aktion |
| --- | --- |
| Neu | Zum Import vorausgewählt |
| Bereits vorhanden | Zum Überspringen vorausgewählt |
| Mögliche Dublette | CSV und Archiv vergleichen und ausdrücklich **Importieren** oder **Überspringen** wählen |
| Fehler | Zeile wird mit Fehlergrund angezeigt und übersprungen |

Über den Statusfilter kannst du gezielt alle **möglichen Dubletten** prüfen. Die Detailansicht hebt Unterschiede hervor. Bei mehreren Archivtreffern kannst du zwischen ihnen wechseln.

Der Abgleich berücksichtigt Buchungsdatum, Betrag mit Vorzeichen, Währung und weitere Merkmale wie IBAN, Gegenpartei, Wertstellung und Verwendungszweck. Jede vorhandene Buchung zählt beim automatischen Abgleich nur einmal. Sind zwei identische Zahlungen in der Datei und eine bereits im Archiv, bleibt die zweite für den Import verfügbar.

Cashonaut speichert den Profilnamen an der Buchung. Bei einem späteren Bankabruf ergänzt es passende CSV-Buchungen um Bankdaten und erhält Beleg- und Topfzuordnungen. Bei unsicheren Treffern kannst du die Buchungen zusammenführen oder getrennt behalten. Der CSV-Import lässt fehlende historische Salden leer und behält den aktuellen gebuchten Kontostand bei.

## Geldtöpfe

Mit Geldtöpfen kannst du zum Beispiel auf demselben Girokonto Rücklagen für Urlaub und Reparaturen führen. Die Seitenleiste zeigt die Salden der aktiven Töpfe. **Ungebunden** ist der Teil des gebuchten Kontostands, der nach Abzug der Topfsalden übrig bleibt.

- Unter **Bankzugänge …** kannst du für jedes Konto Töpfe anlegen, umbenennen und bei einem Saldo von null archivieren. Frühere Zuordnungen bleiben sichtbar.
- Über **Rechtsklick auf eine Buchung → Geldtopf zuordnen** weist du eine gebuchte Einnahme oder Ausgabe in Kontowährung einem Topf zu. Mit **Ungebunden** hebst du die Zuordnung auf.
- Mit **Umschichtung …** verschiebst du Beträge zwischen Töpfen. Du kannst Datum und Verwendungszweck angeben und die Umschichtung später über das Kontextmenü bearbeiten oder löschen.

Umschichtungen sind lokale Einträge in Cashonaut. Sie lösen keine Überweisung bei der Bank aus.

## Belege

Über **Belege importieren …** kannst du mehrere JPEG- oder PNG-Dateien auswählen. Die Vorschau zeigt das Bild und die Angaben zu Händler, Kaufdatum, Gesamtbetrag und Währung. Du kannst diese Angaben von Hand eingeben oder korrigieren und mit **Erneut zuordnen** nach passenden Buchungen suchen.

### Optionale Bilderkennung

Unter **Programmeinstellungen → Belegerkennung** kannst du einen OpenAI-API-Schlüssel und ein Modell hinterlegen. Bei eingerichteter Erkennung überträgt Cashonaut die Belegbilder bereits während der Analyse an die OpenAI-API, bevor du den Import bestätigst. Erkennt das Modell den Belegrahmen, schneidet Cashonaut die Archivkopie entsprechend zu. Für die manuelle Erfassung kannst du den API-Schlüssel leer lassen.

### Buchung auswählen und Beleg öffnen

Cashonaut sucht in allen aktiven Konten nach gebuchten Umsätzen ohne Beleg, deren Betrag und Währung zum Kauf passen. Das Buchungsdatum muss zwischen dem Kaufdatum und sieben Tagen danach liegen. Händlername und zeitliche Nähe helfen bei der Sortierung. Einen eindeutigen Treffer wählt Cashonaut vor. Bei mehreren Treffern entscheidest du selbst.

Für jedes Bild kannst du **Mit Zuordnung**, **Ohne Zuordnung** oder **Nicht importieren** wählen. Cashonaut erkennt identische Bilddateien und weist auf Konflikte hin, wenn mehrere Belege derselben Buchung zugeordnet sind.

> [!IMPORTANT]
> Nach erfolgreichem Import und Prüfung der Archivkopie löscht Cashonaut die jeweilige Quelldatei. Das gilt auch für Belege ohne Buchungszuordnung. Bei erkannten Duplikaten bleibt die Quelle erhalten.

Aktiviere unter **Programmeinstellungen → Buchungstabelle** die Spalte **Beleg**. Ein Klick auf das Belegsymbol öffnet das Bild im Standardbildbetrachter. Beim Überfahren des Symbols mit der Maus siehst du den Dateinamen.

## Datenablage und Sicherungen

Standardmäßig legt Cashonaut das Archiv im Ordner `.cashonaut` deines Benutzerverzeichnisses ab.

| Speicherort | Inhalt |
| --- | --- |
| `Konten.xlsx` | Bankkonfiguration und je Konto ein Tabellenblatt mit Umsätzen, Bankfeldern, Geldtöpfen, Umschichtungen und Belegverweisen |
| `belege/` | Archivierte Belegbilder mit automatisch vergebenen Dateinamen |
| `backups/` | Zeitgestempelte Kopien der Arbeitsmappe vor einem Umsatzabruf oder dem Speichern eines CSV-Imports |
| Java Preferences des Benutzerkontos | CSV-Profile, Tabellenlayout, Fensterpositionen und Einstellungen der Belegerkennung einschließlich API-Schlüssel |

Du kannst beim Start einen anderen Archivpfad als erstes Argument übergeben. Die Ordner `belege/` und `backups/` liegen jeweils neben der Arbeitsmappe.

```sh
java -jar target/cashonaut-1.0.0.jar "/pfad/zum/Archiv/Konten.xlsx"
```

Cashonaut fragt Banking-PIN und TAN bei Bedarf ab. Die Arbeitsmappe enthält Kontodaten und Buchungen im unverschlüsselten XLSX-Format. Beim Speichern liest Cashonaut die neue Datei zur Kontrolle ein und prüft vor dem Ersetzen, ob die bisherige Datei zwischenzeitlich extern geändert wurde.

Für einen Umzug auf einen anderen Rechner brauchst du neben der Arbeitsmappe auch den Ordner `belege/`. Die automatischen Sicherungen enthalten nur die Arbeitsmappe. Die benutzerspezifischen Programmeinstellungen liegen separat in den Java Preferences.

## Technik und Projektunterlagen

Cashonaut verwendet Java Swing mit FlatLaf und MigLayout, EasyFin und hbci4j für den Bankzugriff, Apache POI für Excel-Dateien sowie Apache Commons CSV für den Umsatzimport. Die automatisierten Tests verwenden JUnit 5.

- [Ursprüngliche Spezifikation](etc/Homebanking_V1_Spezifikation.pdf)
- [Ergänzung zu Geldtöpfen](etc/Homebanking_Ergaenzung_Geldtoepfe.pdf)
- [Ergänzung zum Belegimport](etc/Homebanking_Ergaenzung_Belegimport.pdf)
