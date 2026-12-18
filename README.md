# MoveBreath

App Android che misura il respiro con l'accelerometro del telefono appoggiato sull'addome
e guida l'utente, con un biofeedback sonoro, a rallentare gradualmente la frequenza respiratoria.

## Come si usa

1. **Analisi iniziale** (30 s di ambientamento + 1–5 minuti di misura, predefinito 2): sdraiati sulla
   schiena, telefono sull'addome poco sopra l'ombelico. Si respira come sempre: l'app non chiede nulla,
   così registra il respiro abituale. Al termine salva i **valori di partenza**.
   Solo se dal respiro non si capisce con sicurezza quando si inspira, alla fine chiede un respiro profondo.
2. **Biofeedback**: dopo pochi secondi per sistemarsi, la guida (cerchio sullo schermo e tono) parte
   esattamente dal tuo respiro e rallenta di 0,5 atti/min alla volta fino all'obiettivo (predefinito 6 atti/min).

Le istruzioni a schermo e vocali sono frasi brevi, con una sola richiesta per volta.

## Cosa misura

Per ogni ciclo respiratorio:

| simbolo | fase |
|---|---|
| Ti  | inspirazione |
| Tp1 | pausa alla fine dell'inspirazione |
| Te  | espirazione |
| Tp2 | pausa alla fine dell'espirazione |
| Ttot | durata del ciclo (frequenza = 60 / Ttot) |

I valori di partenza sono le mediane sui cicli validi, con intervallo interquartile e coefficiente
di variazione; in più rapporto I:E, Ti/Ttot e la quota di cicli con pause ≥ 0,2 s.

## Metodo di analisi (`app/src/main/java/it/respiro/app/core`)

1. I tre assi dell'accelerometro vengono ricampionati a 25 Hz e filtrati con un passa-basso
   Butterworth a fase nulla. Il passa-basso si adatta alla frequenza respiratoria (circa 6 volte
   la frequenza, tra 0,6 e 1,5 Hz): sui respiri lenti serve più filtraggio per distinguere una pausa vera dal rumore.
2. L'**asse principale** del movimento (analisi delle componenti principali sui 3 assi filtrati
   anche con un passa-alto a 0,03 Hz) è la direzione in cui il telefono si inclina respirando.
   Il segnale respiratorio è la proiezione su questo asse, con la sola deriva lineare rimossa
   (un passa-alto renderebbe in pendenza le pause dei respiri lenti).
3. Il **verso dell'inspirazione** (quale direzione del segnale è inspirazione) si ricava senza chiedere
   nulla alla persona:
   - nell'analisi, dalla forma del respiro spontaneo, con tre indizi tipici del respiro a riposo:
     l'inspirazione dura meno dell'espirazione; la pausa dopo l'espirazione è più lunga di quella dopo
     l'inspirazione; l'espirazione è passiva, con il flusso massimo all'inizio e poi un rallentamento
     graduale. Ogni indizio vale da −1 a +1; con un totale di almeno 1 il verso è considerato sicuro.
     Altrimenti, a misura finita, l'app chiede un solo respiro profondo e lo usa per decidere;
   - nel biofeedback, dal confronto con la guida (correlazione su almeno 20 s): chi segue la guida inspira quando sale.
   Se il verso fosse sbagliato la frequenza resterebbe corretta, ma Ti/Te e Tp1/Tp2 risulterebbero scambiati.
4. Picchi e valli vengono trovati con un algoritmo a isteresi (zig-zag), robusto a respiri irregolari.
5. Le **pause** attorno a ogni picco e valle sono i tratti in cui il flusso (derivata del segnale)
   resta sotto il 10% del flusso di picco della fase adiacente e il segnale resta entro il 15%
   dell'ampiezza dal picco. I confini sono interpolati tra i campioni.
6. I cicli con durate o ampiezze non plausibili (movimenti, colpi di tosse) vengono scartati.

Su respiri simulati con rumore, deriva e campionamento irregolare (`app/src/test`) l'errore sulle
mediane delle quattro fasi è inferiore a 0,1 s per un respiro a riposo con pause, e arriva a circa
0,3 s per respiri molto lenti (~5 atti/min). Con un respiro senza pause reali l'algoritmo riporta
pause di circa 0,13 s, sottratte a inspirazione ed espirazione: è l'effetto della soglia sul flusso.
Sono verifiche su segnali simulati: la validazione su persone reali (per esempio contro una fascia
respiratoria o un pneumotacografo) resta da fare.

## Biofeedback (`core/Pacer.kt`)

- Lo schema della guida parte dalle durate di partenza. Rallentando, il tempo aggiunto va per il 50%
  all'espirazione, 30% all'inspirazione, 15% alla pausa dopo l'espirazione e 5% alla pausa dopo l'inspirazione.
- Un cambio di frequenza viene applicato solo all'inizio del respiro successivo.
- Un respiro è "a ritmo" se dura almeno il 90% di quello della guida. Dopo 4 respiri a ritmo di fila
  (e almeno 45 s allo stesso livello) la guida rallenta di un passo. 
- **Strategia prudente, solo riduzione**: se per 3 respiri di fila la persona respira già più lenta
  della guida (almeno il 10%), la guida la segue e rallenta fino al suo ritmo, al massimo di 1 atto/min
  per volta e mai sotto l'obiettivo. Se la persona respira più veloce, la guida non accelera mai:
  resta al suo ritmo e aspetta.
- **Partenza**: la guida parte dalla frequenza dell'ultima prova (salvata sempre, anche se con pochi
  respiri validi, con un avviso). Nei 30 s di ambientamento l'app ascolta il respiro: se in quel
  momento è già più lento della prova, la guida parte da lì. Non parte mai più veloce.
- **Premio musicale**, scelto nelle impostazioni:
  - *archi integrati*: accordi d'archi sintetizzati con attacco e rilascio lenti (circa 1 s e 3,5 s),
    che formano una progressione Do – La minore – Fa – Sol un respiro riuscito dopo l'altro; un accordo
    più pieno quando la tua frequenza scende; un accordo lungo che si apre quando la guida rallenta;
  - *un brano dal telefono*: la musica cresce dolcemente quando respiri a ritmo e sfuma quando ti fermi,
    riprendendo ogni volta da dove era rimasta.
- Il tono guida sale durante l'inspirazione, resta fermo nelle pause e scende durante l'espirazione:
  si può seguire a occhi chiusi.

## Voce

- L'app include una voce registrata (`app/src/main/assets/voce/<frase>.mp3`), usata per impostazione predefinita.
- Si può sostituire con registrazioni proprie scegliendo una cartella: ogni file ha il nome della frase
  (elenco completo in `docs/frasi_da_registrare.txt`; mp3, m4a, ogg o wav). Le frasi mancanti usano quelle incluse.
  Per aggiungerle all'app basta copiarle in `assets/voce/<nome>.mp3`.
- Se una registrazione manca o non si apre, quella frase viene detta dalla sintesi vocale
  (la voce italiana di qualità più alta installata, oppure quella scelta nelle impostazioni).

## Dati

Ogni registrazione salva in `Android/data/it.respiro.app/files/` tre CSV: dati grezzi
(`tempo_s,ax,ay,az`), cicli (Ti, Tp1, Te, Tp2, Ttot, validità) e, nel biofeedback, la traccia della guida.

## Build

GitHub Actions esegue i test e produce l'APK di debug (artefatto `respiro-debug-apk`).
In locale: `gradle testDebugUnitTest assembleDebug`.

## Progressi

La scheda "I tuoi progressi" raccoglie, con data e ora, ogni prova del respiro e ogni training.
Una frase riassume se il respiro a riposo è diventato più lento; due grafici mostrano il ritmo a
riposo prova dopo prova e, per ogni training, il ritmo all'inizio e alla fine. Alla fine di ogni
training un grafico mostra il ritmo della persona e quello della guida minuto per minuto.

## Icona

Il simbolo è in `app/src/main/res/drawable/simbolo.xml`, che punta a una delle tre proposte
(`simbolo_a` onda nel cerchio, `simbolo_b` fiore di loto, `simbolo_c` cerchi sull'acqua).

## Come funziona

La scheda "Come funziona" (`HowToActivity.kt`) spiega in parole semplici a cosa serve l'app, come funziona e come si usa. Il pulsante "Ascolta" la legge ad alta voce, un paragrafo alla volta (registrazioni `cf_01` … `cf_14`, altrimenti voce di sintesi); toccando un paragrafo la lettura parte da lì.

## Schermo grande e uso a occhi chiusi

- **Schermo grande** (`BigScreen.kt`, `ScreenActivity.kt`, `assets/schermo/index.html`): dal pulsante "Schermo grande" della pagina iniziale (istruzioni passo per passo e cosa fare se non si apre), il telefono avvia un piccolo server web (porta 8080) e mostra l'indirizzo da scrivere nel browser di un PC, tablet o TV sulla stessa rete Wi-Fi (va bene anche l'hotspot del telefono). La pagina mostra in grande il cerchio della guida, la frase del momento, guida e respiro in respiri al minuto, l'onda del respiro con le fasi e, alla fine, il risultato con il grafico guida/tu. Nessun dato esce dalla rete di casa.
- **Training senza rifare la prova**: il biofeedback parte dall'ultima prova; il ritmo di partenza si può cambiare a mano (le fasi seguono le proporzioni dell'ultima prova). Senza nessuna prova parte da 12 respiri/min, modificabile.
- **A voce**: le frasi nuove non ancora registrate non usano la voce sintetica durante gli esercizi (solo in "Come funziona"). oltre alle indicazioni di prima, l'app spiega la guida durante l'ambientamento, dice quando inizia la misura, "Sei a metà", "Ultimo minuto" e, alla fine, il risultato della prova o del training in una frase.

## Suoni guida e immagine

- **Suono guida** (Impostazioni > Guida, con un respiro di prova): tono morbido, onda del mare (fruscio filtrato), accordo caldo, binaurale (solo in cuffia: la destra è 6 Hz più alta della sinistra). Tutti salgono con l'inspirazione, restano fermi nelle pause e scendono con l'espirazione.
- **Immagine della guida**: il cerchio (predefinito) oppure, come opzione, un frattale a sei bracci (`Fractal.kt`) che si apre con l'inspirazione e si chiude con l'espirazione, lento e a basso contrasto. La scelta vale anche per lo schermo grande.
