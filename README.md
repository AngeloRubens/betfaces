# BetFaces

Demo tecnica di scommesse live in Jakarta Faces **senza sessione**: squadre inventate, gettoni
senza valore, nessun denaro. Non è un servizio di gioco e non è affiliata ad alcun operatore.

| Componente | Versione |
|---|---|
| GlassFish Embedded (web) | 8.0.6-SNAPSHOT |
| Mojarra | 4.1.24, sostituita nel JAR del server (`scripts/swap-mojarra.py`) |
| PrimeFaces | 17.0.0-M3 |
| OmniFaces | 5.6.1 (5.5.8 su Quarkus) |

## Cosa c'è

Calcio (1 X 2, over/under 2.5 gol), tennis (vincente, con set e game) e basket (vincente, over/under
punti). La barra degli sport filtra nel browser, senza chiedere nulla al server. Le multiple possono
unire sport diversi.

Bonus di benvenuto, bonus giornaliero, tre coupon di prova (`BENVENUTO100`, `TRIPLETTA50`, `FACES25`)
e due premi (prima vincita, multipla vincente). Sono gettoni senza valore. Ognuno si ritira una volta,
solo con una POST, anche se si clicca due volte. Stanno nel `BetStore`: valgono per il nodo, e dopo due
ore di inattività l'account può essere dimenticato, insieme a ciò che aveva ritirato. Cancellando il
cookie si diventa un giocatore nuovo.

## La pagina

In alto un `p:toolbar` con marchio, menu (`p:tabMenu`, col numero di scelte sulla schedina) e saldo; sul
telefono il menu sta in basso. Schedina, giocate e bonus sono le tre schede (`p:tabView`) di un `p:sidebar`:
su schermo largo una colonna accanto agli eventi, sul telefono un cassetto sopra di essi. Sopra il
tabellone un invito ai bonus e una partita in evidenza; le partite già finite sono in fondo alla loro
tabella, attenuate (quelle che finiscono a pagina aperta restano dove sono fino al ricaricamento).
Svuotare la schedina chiede conferma (`p:confirmDialog`), durante l'invio di una giocata la schedina è
coperta da `p:blockUI`: nessuno dei due fa richieste in più.

`scripts/weight.py` misura nel browser i byte di una prima visita e salva le schermate, chiare e scure,
da schermo largo e da telefono; la CI lo esegue sui tre runtime.

## Davanti a un CDN
Gli stemmi arrivano da jsDelivr (`CDNResourceHandler` di OmniFaces), che serve questo repository al tag
indicato in `web.xml`: dopo aver modificato uno stemma serve un tag nuovo. Il browser di chi visita
contatta quindi `cdn.jsdelivr.net`.

La pagina è uguale per tutti (`s-maxage=5`): il CDN deve rispettarlo, togliere i cookie dalle GET
(tranne `primefaces.theme` e `primefaces.dir`, che vanno lasciati passare senza cache) e non mettere
mai in cache le POST. `scripts/edge.vcl` è un esempio per Varnish, provato in CI.

## Schedina
Vive nel browser e resta dopo un ricaricamento; il server ricontrolla tutto al momento della giocata.
Con partite diverse diventa una giocata multipla (al massimo 8): paga il prodotto delle quote, solo se
tutte vincono, fino a 100.000 gettoni. Se una quota si muove, un mercato si sospende, una partita
finisce o le quote smettono di arrivare per 5 secondi, "Gioca" si blocca e la schedina lo dice. Le
quote migliori vengono accettate in automatico, se non si toglie la spunta. C'è la vincita potenziale
e ci sono le puntate rapide. Chi non riceve gli aggiornamenti (WebSocket bloccato dalla rete, o
nodo con già 5.000 collegati) vede le quote ma non può giocare.

## Architettura

Le dipendenze puntano solo verso l'interno, e `ArchitectureTest` fallisce se un import va nel verso
sbagliato.

| Package (`it.betfaces.`) | Contiene | Può usare |
|---|---|---|
| `domain.betting`, `domain.feed`, `domain.reward` | giocate, partite e quote, premi: Java puro | solo il dominio |
| `application`, `application.port` | la facciata, le regole di gioco, comandi, risultati e le porte `BetStore` e `OddsFeed` | dominio |
| `infrastructure.store`, `infrastructure.feed` | il deposito in memoria e il palinsesto simulato | dominio, applicazione |
| `web.faces`, `web.api`, `web.socket`, `web.security` | pagine, API JSON, socket delle quote, identità e sessioni vietate | dominio, applicazione |
| `config` | il cablaggio: l'unico punto che sceglie le implementazioni | tutto il resto |

La schedina non si calcola nel browser: la pagina tiene solo le scelte e le manda sul socket delle quote;
il server risponde, con le parole del bundle, usando la stessa regola di prezzo e gli stessi arrotondamenti
che poi giudicano la giocata, e solo quando la risposta cambia. "Gioca" resta bloccato finché la risposta
non riguarda esattamente la schedina com'è ora. Gli script sono moduli ES, uno per comportamento, in
`resources/app`, collegati da `main.js` e caricati con una import map degli URL versionati. I limiti che
script e server devono condividere stanno solo in Java (`web.Protocol` e le classi di dominio): la pagina
li riceve come attributi `data-`, come i testi.

## Traffico

La pagina ha un solo WebSocket (`/ws/odds`) e dice al server quali partite vuole: le righe visibili
(o quasi), mentre la scheda è in primo piano. Il messaggio è
`{"slots":[0,1,7]}`, dove lo slot è il posto sul tabellone: la partita che lo occupa dopo arriva da
sé. Ogni secondo arrivano, delle partite chieste, solo i campi cambiati (un messaggio vuoto se nulla è
cambiato); nomi ed etichette viaggiano solo con la partita intera: appena chiesta, quando un'altra prende
il suo posto, ogni 10 secondi e a chi ha saltato un invio. A un client lento non si accoda nulla: riceve
l'ultimo stato al primo invio possibile. I messaggi sono numerati per connessione: se ne manca uno la
pagina blocca le quote e manda `resync`. Con la scheda nascosta la connessione viene chiusa, e al
ritorno riaperta; se cade si riprova con attese esponenziali e casuali. Nessuno dei tre runtime negozia
`permessage-deflate` per questo endpoint. Una riga appena comparsa non offre
quote finché la sua partita non è arrivata. La schedina viaggia sullo stesso socket (vedi sopra), e le sue
partite non vanno seguite sul tabellone. Il server
tiene l'elenco solo sulla connessione e chiude chi manda messaggi non validi, troppo lunghi, partite
sconosciute o più di 6 cambi al secondo (20 di fila).

Il saldo non viene chiesto a intervalli fissi, e le partite delle giocate aperte non vengono seguite.
Il portafoglio disegna un `p:poll` solo se c'è una giocata aperta, con un intervallo calcolato dal
server: poco dopo l'accettazione se è in attesa, altrimenti poco dopo la fine della prima partita ancora
in corso (per il tennis, che non ha una durata fissa, il primo momento in cui può finire, calcolabile dal
punteggio e senza rivelare come andrà), con un piccolo ritardo casuale. In più: una richiesta al ritorno
sulla scheda, e ripetizioni ogni 5 secondi, una alla volta, finché una risposta manca, è un errore o non
arriva entro 10 secondi (15 per una giocata). Con la scheda
nascosta non parte nulla. Il saldo in alto si aggiorna insieme al portafoglio, con gli stessi `update`.

## Runtime

Lo stesso codice gira su tre runtime, tutti provati in CI su due nodi.

| Runtime | Faces | Avvio |
|---|---|---|
| GlassFish Embedded Web 8.0.6-SNAPSHOT | Mojarra 4.1.24 | `scripts/glassfish.sh` |
| Open Liberty 26.0.0.11 | Mojarra 4.1.24 | `scripts/liberty.sh` |
| Quarkus 3.40 (`quarkus/pom.xml`) | MyFaces: Quarkus non supporta Mojarra | `scripts/quarkus.sh` |

## Come è fatta

- Vista transient, bean solo `@RequestScoped` e `@ApplicationScoped`, `NoSessionGuard` e `NoSessionFilter`:
  una `HttpSession` è un errore in ogni stage, `Production` compreso.
- Identità in un cookie firmato (HMAC). Tutti i nodi devono avere lo stesso `BETFACES_SECRET`.
- Feed simulato calcolato da seme e orologio: ogni nodo ottiene le stesse partite senza parlarsi.
- Quote in push da un endpoint Jakarta WebSocket senza identificativi legati al nodo.
- Le scelte della schedina restano nel browser, prezzi e totali li calcola il server; alla giocata la quota
  è controllata subito e di nuovo dopo 4 secondi di attesa: passa se si è mossa al massimo del 5%.
- Saldo e giocate dietro l'interfaccia `BetStore`, con operazioni atomiche e chiave di idempotenza.

## Strati e punti d'ingresso

Le regole stanno in classi Java senza tipi web (`domain`, `application`) e dietro un'unica facciata,
`it.betfaces.application.BettingFacade`: riceve l'id del giocatore e record serializzabili, risponde con codici
di esito. La pagina Faces, l'API JSON (`ApiResource`) e il socket la usano e si limitano ad adattare;
validazioni e testi sono in un posto solo. I testi (nome dell'applicazione compreso) stanno nel
resource bundle `src/main/resources/it/betfaces/messages.properties`: la pagina lo legge come `#{msg}`, lo
script li riceve come attributi `data-`, i test leggono lo stesso file. L'interfaccia non ha annotazioni
EJB (Quarkus non ha EJB e l'EJB remoto non è nel Web Profile): per esporla in remoto basta un modulo a
parte con un bean `@Stateless @Remote` che delega, per scalare la logica su un server applicativo
completo, insieme a un `BetStore` condiviso.

## API JSON

| Metodo | Percorso | Note |
|---|---|---|
| GET | `/api/board` | partite e quote, uguale per tutti (`s-maxage=5`) |
| POST | `/api/wallet` | saldo e giocate; assegna il cookie d'identità a chi non l'ha |
| GET | `/api/wallet` | saldo e giocate di chi ha il cookie, altrimenti 401; `private, no-store` |
| POST | `/api/bets` | `{"key": "<uuid>", "stake": 10, "takeHigher": false, "picks": [{"matchId": "0-1", "selection": "HOME", "odds": 200}]}` |
| GET | `/api/promotions` | bonus, coupon e premi, con quelli già ritirati; `private, no-store` |
| POST | `/api/promotions/claim` | `{"kind": "COUPON", "code": "FACES25"}`; `kind`: `WELCOME`, `DAILY`, `COUPON`, `PRIZE` |

Ogni errore è JSON con un `message`, tranne il 403 a una POST di un altro sito.

Le POST richiedono l'header `Origin` dello stesso sito (o `Sec-Fetch-Site: same-origin`). Davanti a un
CDN tutto ciò che è sotto `/api/`, tranne `/api/board`, va passato senza cache e con il suo cookie.

## Stile e Figma

PrimeFaces 17 usa design token (variabili CSS). Quelli del marchio stanno in
`design/betfaces.tokens.json`, formato W3C Design Tokens:

1. In Figma, con Tokens Studio, importa `aura.dark.tokens.json` (nell'artefatto della CI, dentro
   `primefaces-tokens.zip`) e poi `design/betfaces.tokens.json`.
2. Dopo una modifica, riporta il JSON nel repository ed esegui `scripts/tokens.py`: rigenera
   `tokens.css`. La CI fallisce se i due file non corrispondono.

Il configuratore di temi cambia preset, schema e densità per il singolo visitatore: preset e direzione
viaggiano in cookie, il resto resta nel browser. Lo schema predefinito segue il sistema operativo.

## Limiti attuali

- `InMemoryBetStore` è locale al nodo: saldo e giocate **non** si spostano tra nodi e si perdono al
  riavvio. Serve un adattatore distribuito (per esempio Redis).
- Le quote cambiano solo a passi: minuto di calcio e azione di basket ogni 4 secondi, game di tennis ogni 9.
- Nessuna protezione da bot o abusi.
- Un client WebSocket che smette di leggere perde il posto, ma su GlassFish e Quarkus la connessione
  TCP può restare aperta: va chiusa dal proxy.

## Dietro un proxy

Il controllo CSRF accetta `Sec-Fetch-Site: same-origin`; i browser che non lo inviano richiedono che
il proxy conservi l'header `Host`. Con TLS sul proxy va impostato `X-Forwarded-Proto: https`, così il
cookie è `Secure`.

## Eseguire

La build, i test e l'avvio su due nodi avvengono in GitHub Actions (`.github/workflows/ci.yml`).
Gli artefatti `betfaces-<runtime>` contengono WAR, log e schermate. Gli stessi passi in locale:

```bash
mvn verify
scripts/glassfish.sh setup && scripts/glassfish.sh start   # porte 8080 e 9080; anche liberty.sh, quarkus.sh
python3 -I scripts/e2e.py
scripts/glassfish.sh stop
```

Variabili: `BETFACES_SECRET` (almeno 32 byte), `BETFACES_SEED`, `BETFACES_MATCHES` (partite di calcio,
12 di norma; tennis e basket ne hanno 8), `BETFACES_MAX_CLIENTS` (socket per nodo, 5.000 di norma),
`BETFACES_MAX_ACCOUNTS` (account in memoria, 10.000 di norma), `BETFACES_HEAP` (memoria di ogni nodo GlassFish,
`1g` di norma: con 5.000 collegati 384 MB si riempiono e la JVM ripete pulizie complete della memoria; Liberty e
Quarkus usano il massimo che la JVM sceglie da sé, un quarto della memoria della macchina), `BETFACES_STATS` (`true` solo per le prove di
carico: scrive nel log la durata dei giri di invio e marca i messaggi con l'ora).

La prova di carico è in `.github/workflows/load.yml` (a mano, o con un push su un ramo `check/load*`):
generatore e server girano sullo stesso runner, quindi i numeri servono a confrontare due versioni, non a
dire quanto regge un server.

### In un Codespace

`.devcontainer/devcontainer.json` prepara Java 21 e Maven, compila, avvia `scripts/glassfish.sh` e
inoltra la porta 8080. Non è stato ancora provato in un Codespace.
