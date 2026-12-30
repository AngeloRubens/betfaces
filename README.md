# Quotaviva

Demo tecnica di scommesse live in Jakarta Faces **senza sessione**: squadre inventate, gettoni
senza valore, nessun denaro. Non è un servizio di gioco e non è affiliata ad alcun operatore.

| Componente | Versione |
|---|---|
| GlassFish Embedded (web) | 8.0.6-SNAPSHOT |
| Mojarra | 4.1.24, sostituita nel JAR del server (`scripts/swap-mojarra.py`) |
| PrimeFaces | 17.0.0-M3 |
| OmniFaces | 5.6.1 |

## Come è fatta

- Vista transient, bean solo `@RequestScoped` e `@ApplicationScoped`, `NoSessionGuard` che fallisce
  alla prima `HttpSession`.
- Identità in un cookie firmato (HMAC). Tutti i nodi devono avere lo stesso `QUOTAVIVA_SECRET`.
- Feed simulato calcolato da seme e orologio: ogni nodo ottiene le stesse partite senza parlarsi.
- Quote in push da un endpoint Jakarta WebSocket senza identificativi legati al nodo.
- Schedina nel browser; il server ricontrolla la quota e la ricontrolla dopo 4 secondi di attesa.
- Saldo e giocate dietro l'interfaccia `BetStore`, con operazioni atomiche e chiave di idempotenza.

## Stile e Figma

PrimeFaces 17 usa design token (variabili CSS). Quelli del marchio stanno in
`design/quotaviva.tokens.json`, formato W3C Design Tokens:

1. In Figma, con Tokens Studio, importa `aura.dark.tokens.json` (nell'artefatto della CI, dentro
   `primefaces-tokens.zip`) e poi `design/quotaviva.tokens.json`.
2. Dopo una modifica, riporta il JSON nel repository ed esegui `scripts/tokens.py`: rigenera
   `tokens.css`. La CI fallisce se i due file non corrispondono.

Il configuratore di temi nella pagina cambia preset, schema chiaro/scuro e densità solo nel browser.

## Limiti attuali

- `InMemoryBetStore` è locale al nodo: saldo e giocate **non** si spostano tra nodi e si perdono al
  riavvio. Serve un adattatore distribuito (per esempio Redis).
- Le quote cambiano solo con il minuto di gioco (ogni 4 secondi).
- Nessuna protezione da bot o abusi.

## Eseguire

La build, i test e l'avvio su due nodi avvengono in GitHub Actions (`.github/workflows/ci.yml`).
L'artefatto `quotaviva` contiene WAR, log e una schermata. Gli stessi passi in locale:

```bash
mvn verify
scripts/glassfish.sh setup && scripts/glassfish.sh start   # porte 8080 e 9080
python3 -I scripts/e2e.py
scripts/glassfish.sh stop
```

Variabili: `QUOTAVIVA_SECRET` (almeno 32 byte), `QUOTAVIVA_SEED`, `QUOTAVIVA_MATCHES`.
