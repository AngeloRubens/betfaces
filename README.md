# Quotaviva

Demo tecnica di scommesse live in Jakarta Faces **senza sessione**: squadre inventate, gettoni
senza valore, nessun denaro. Non è un servizio di gioco e non è affiliata ad alcun operatore.

| Componente | Versione |
|---|---|
| GlassFish Embedded (web) | 8.0.6-SNAPSHOT |
| Mojarra | 4.1.24, sostituita nel JAR del server (`scripts/swap-mojarra.py`) |
| PrimeFaces | 17.0.0-M3 |
| OmniFaces | 5.6.1 (5.5.8 su Quarkus) |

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
- Identità in un cookie firmato (HMAC). Tutti i nodi devono avere lo stesso `QUOTAVIVA_SECRET`.
- Feed simulato calcolato da seme e orologio: ogni nodo ottiene le stesse partite senza parlarsi.
- Quote in push da un endpoint Jakarta WebSocket senza identificativi legati al nodo.
- Schedina nel browser; il server ricontrolla la quota e la ricontrolla dopo 4 secondi di attesa: passa
  se la quota si è mossa al massimo del 5%.
- Saldo e giocate dietro l'interfaccia `BetStore`, con operazioni atomiche e chiave di idempotenza.

## Stile e Figma

PrimeFaces 17 usa design token (variabili CSS). Quelli del marchio stanno in
`design/quotaviva.tokens.json`, formato W3C Design Tokens:

1. In Figma, con Tokens Studio, importa `aura.dark.tokens.json` (nell'artefatto della CI, dentro
   `primefaces-tokens.zip`) e poi `design/quotaviva.tokens.json`.
2. Dopo una modifica, riporta il JSON nel repository ed esegui `scripts/tokens.py`: rigenera
   `tokens.css`. La CI fallisce se i due file non corrispondono.

Il configuratore di temi cambia preset, schema e densità per il singolo visitatore: preset e direzione
viaggiano in cookie, il resto resta nel browser. Lo schema predefinito segue il sistema operativo.

## Limiti attuali

- `InMemoryBetStore` è locale al nodo: saldo e giocate **non** si spostano tra nodi e si perdono al
  riavvio. Serve un adattatore distribuito (per esempio Redis).
- Le quote cambiano solo con il minuto di gioco (ogni 4 secondi).
- Nessuna protezione da bot o abusi.
- Un client WebSocket che smette di leggere perde il posto, ma su GlassFish e Quarkus la connessione
  TCP può restare aperta: va chiusa dal proxy.

## Dietro un proxy

Il controllo CSRF accetta `Sec-Fetch-Site: same-origin`; i browser che non lo inviano richiedono che
il proxy conservi l'header `Host`. Con TLS sul proxy va impostato `X-Forwarded-Proto: https`, così il
cookie è `Secure`.

## Eseguire

La build, i test e l'avvio su due nodi avvengono in GitHub Actions (`.github/workflows/ci.yml`).
L'artefatto `quotaviva` contiene WAR, log e una schermata. Gli stessi passi in locale:

```bash
mvn verify
scripts/glassfish.sh setup && scripts/glassfish.sh start   # porte 8080 e 9080; anche liberty.sh, quarkus.sh
python3 -I scripts/e2e.py
scripts/glassfish.sh stop
```

Variabili: `QUOTAVIVA_SECRET` (almeno 32 byte), `QUOTAVIVA_SEED`, `QUOTAVIVA_MATCHES`.
