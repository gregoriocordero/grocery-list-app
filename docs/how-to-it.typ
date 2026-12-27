#import "index.typ": *
#import "shots.typ" as s
#set document(title: "Lista della spesa: come si usa", author: "Grocery List", date: none)
#set page(paper: "a4", margin: 2cm, numbering: "1")
#set text(size: 11pt, lang: "it")
#set par(justify: true)
#set heading(numbering: "1.")
#set figure(gap: 0.6em)

#let ready = ("lists", "list", "item-editor", "list-reorder", "inventory", "template", "new-list", "import", "settings", "share-invite", "join", "join-waiting", "share-request", "share-members", "move-old", "move-new", "settings-privacy", "search")
#let shot(name, caption) = s.shot("images/it/", ready, name, caption)
#let pair = s.pair

#align(center)[
  #v(2cm)
  #text(size: 24pt, weight: "bold")[Lista della spesa: come si usa]
  #v(0.4cm)
  #text(size: 12pt)[Versione 0.3.5 per Android]
  #v(1cm)
]

#outline(title: [Indice], depth: 1)
#pagebreak()

Le parole in grassetto sono pulsanti e titoli sullo schermo. Il pulsante *?* in alto in una pagina avvia il tour di quella pagina. I dati nelle immagini sono inventati.

= La prima lista
#idx("Lista", "crearla")

+ Apri l'app. La prima volta, tocca *Mostra il tour* oppure *Inizia*.
+ Tocca *Nuova lista*, scrivi il *Nome*, sotto *Parti da* scegli *Modello* o *Lista vuota*, poi tocca *Crea*.
+ Se ti serve un'altra categoria tocca *Aggiungi categoria*, poi *Aggiungi elemento*.
+ Tocca un elemento per cambiarne *Nome*, *Categoria*, *Unità* o *Numero da comprare*, poi tocca *Salva*.

*Risultato:* la lista mostra categorie ed elementi.

#pair(shot("lists", [La pagina Liste.]), shot("new-list", [Una nuova lista.]))
#pair(shot("list", [Una lista.]), shot("item-editor", [Modifica di un elemento.]))

Nella pagina Liste, tieni premuta una lista per aprirne il menu senza aprire la lista. Il menu ha le stesse voci che ci sono dentro la lista, tranne *Riordina*: *Spunta tutti* e *Togli tutte le spunte* (ciascuna solo quando cambia qualcosa), *Condividi*, *Esporta*, *Copia lista*, *Rinomina* ed *Elimina lista*. Una lista di sola lettura offre solo *Copia lista*. Un tocco apre comunque la lista.

Per cambiare l'ordine apri *Menu*, tocca *Riordina*, trascina le maniglie e tocca *Fine*. Con TalkBack puoi usare *Sposta su* e *Sposta giù*.

Per spuntare o togliere la spunta a tutti gli elementi in una volta, apri *Menu* e tocca *Spunta tutti* o *Togli tutte le spunte*. Valgono per tutti gli elementi della lista, anche per quelli che *Da comprare* nasconde, e non compaiono in una lista di sola lettura. *Togli tutte le spunte* chiede conferma e non cambia la scorta. *Spunta tutti* chiede conferma, tranne quando l'*Inventario* è attivo: allora mostra un'unica lista, *Quanti ne hai comprati?*, con ogni elemento ancora da comprare, ognuno con il suo numero (il numero da comprare, o 1). *Salva* spunta gli elementi e aggiunge i numeri alla scorta. *Salta* chiede se aggiungere alla scorta il numero da comprare di ogni elemento (1 se non ne ha uno) oppure non aggiungere nulla. In entrambi i casi gli elementi vengono spuntati. *Annulla* nella prima domanda non cambia nulla. *Annulla* nella seconda domanda torna alla prima.

#shot("list-reorder", [Il riordino.])

== Cercare e copiare
#idx("Cerca")
#idx("Copia")

+ Tocca *Cerca* e scrivi una parte del nome. Nella pagina Liste cerca in tutte le liste. In una lista il pulsante è accanto a *Da comprare* e *Tutti* e cerca in quella lista, anche tra gli elementi che *Da comprare* nasconde.
+ Tocca un risultato per vedere l'elemento nella sua lista, oppure il suo cerchio per spuntarlo.
+ Per copiare una lista apri *Menu*, tocca *Copia lista* e dai un nome alla copia. I suoi elementi sono tutti da comprare, la scorta è 0 e non è condivisa. Puoi copiare anche una lista di sola lettura, e la copia si può modificare.
+ Per copiare un elemento, aprilo, tocca *Duplica*, cambia quello che serve e tocca *Salva*.

#shot("search", [La ricerca.])

= Fare la spesa
#idx("Spesa")

+ Scegli *Da comprare* per vedere solo quello che manca.
+ Tocca il cerchio accanto a un elemento quando l'hai preso. Con l'inventario attivo, il suo numero da comprare, o 1, va subito nella scorta. Per scrivere un altro numero, tieni premuto il cerchio, scrivi il numero e tocca *Salva*.
+ Per rimetterlo nella lista, tocca di nuovo il cerchio. Un elemento spuntato resta visibile in *Da comprare* finché non tocchi un filtro; dopo, scegli *Tutti* per trovarlo. Se lo fai restando su questa pagina, si toglie dalla scorta solo il numero che la spunta ha aggiunto. Quando cambi pagina, togliere la spunta lascia la scorta com'è.

*Risultato:* l'elemento esce dalla vista *Da comprare*.

Con *Inventario* attivo nelle Impostazioni, ogni riga mostra due numeri, per esempio *3/1*: 3 da comprare, 1 in scorta. Senza numero da comprare la riga mostra un trattino: *–/1*. Con *Inventario* disattivato, una riga mostra *Compra 3* se ha un numero da comprare, altrimenti niente.

= Le scorte
#idx("Inventario")
#see-also("Scorta", "Inventario")

+ In una lista, tocca il pulsante *Inventario* in alto.
+ Usa i pulsanti meno e più, oppure tocca il numero e scrivi quello giusto.
+ Quando il meno porta la scorta a 0, rispondi a *Rimettilo nella lista?*.
+ Tocca *Torna alla lista*.

*Risultato:* un elemento senza scorta mostra *Esaurito* e resta nella pagina.

Il secondo numero di una riga nella pagina Lista è questa scorta.

#shot("inventory", [La pagina Inventario.])

Per non contare più, apri *Impostazioni* (l'ingranaggio in alto a destra nella pagina *Liste*) e disattiva *Inventario*. I numeri restano.

= Il modello
#idx("Modello")

Il modello è l'insieme di categorie con cui inizia una nuova lista.

+ Apri *Impostazioni*, poi *Modello*.
+ Tocca *Aggiungi categoria*, oppure tocca una categoria per rinominarla o eliminarla. *Riordina* cambia l'ordine.
+ *Reimposta i 12 nomi originali* riporta i primi nomi; scegli *Tieni le mie categorie* o *Togli le mie categorie*.

*Risultato:* la prossima lista nuova usa il nuovo modello. Le liste esistenti non cambiano.

#shot("template", [La pagina Modello.])

= Esportare e importare
#idx("Esporta")
#idx("Importa")

+ In una lista, apri *Menu* e tocca *Esporta*. Scegli dove mandare il file.
+ Per aprire un file così, tocca *Importa file* nella pagina Liste e scegli il file.
+ Controlla nomi e conteggi, poi tocca *Crea lista*, oppure *Annulla*.

*Risultato:* una nuova lista su questo telefono. Non è condivisa. Non cambia nulla finché non tocchi un pulsante.

L'importazione è già completata. Dopo *Crea lista* o *Sostituisci modello*, l'app chiede se eliminare il file. Tocca *Elimina* o *Tieni*. L'app chiede solo quando l'app di archiviazione permette di eliminare il file e il file non è cambiato da quando l'hai scelto, e mai dopo un backup.

*Attenzione:* il file non è cifrato. Chi lo ha può leggere la lista.

La pagina *Modello* ha *Esporta modello* e *Importa modello*.

#shot("import", [La pagina Importa.])

= Backup e ripristino
#idx("Backup")
#idx("Ripristino")

+ Apri *Impostazioni*, tocca *Salva backup di tutte le liste*, leggi l'avviso e tocca *Salva backup*.
+ Conserva il file in un posto sicuro, fuori dal telefono.
+ Per ripristinare, tocca *Ripristina backup* e scegli il file.
+ Spunta *Sostituisci anche il modello* solo se vuoi il modello del backup, poi tocca *Crea tutte le liste*.

*Risultato:* le liste del backup vengono aggiunte come liste nuove. Nessuna delle tue liste viene sostituita. Non sono condivise.

*Attenzione:* il backup non è cifrato. Non contiene chiavi né membri, quindi non può far tornare condivisa una lista.

== Backup automatico
#idx("Backup automatico")

+ Apri *Impostazioni*. In *Backup automatico*, accanto a *Salva backup di tutte le liste*, scegli *Ogni giorno*, *Ogni settimana* o *Ogni mese*.
+ Scegli il file una volta sola. Ogni backup ne sostituisce il contenuto. Con *Cambia file* ne scegli un altro. Se il file che scegli contiene già un backup con delle liste, l'app chiede prima di sostituirlo. Quando sul telefono non ci sono liste, quel backup resta com'è.

*Risultato:* in quel file finisce lo stesso contenuto di *Salva backup di tutte le liste*. Le Impostazioni mostrano l'ultimo backup e l'ultimo non riuscito. È *Disattivato* finché non lo attivi. Il file non è cifrato.

#shot("settings", [Le Impostazioni.])

= Condividere una lista
#idx("Condividi")
#idx("Invito")
#idx("Partecipa a una lista")

Una lista condivisa viaggia cifrata attraverso i relay, server gratuiti gestiti da sconosciuti. Chi la condivide per primo ne è il creatore. Una lista ha al massimo 8 membri.

== Tu inviti

+ Apri la lista, poi *Menu*, *Condividi*.
+ Scrivi *Il tuo nome (facoltativo)* e tocca *Condividi*.
+ Se vuoi, attiva *Per una sola persona*, poi tocca *Nuovo invito*.
+ Fai scansionare il codice QR all'altra persona, oppure tocca *Invia il link*. L'invito vale 24 ore.

#shot("share-invite", [Un invito.])

== La nuova persona chiede di entrare

+ Da *Partecipa a una lista* scansiona il codice con *Scansiona il codice QR*, oppure apri il link. Se si apre una pagina web, tocca *Apri nell'app*.
+ Scrivi *Il tuo nome* e tocca *Chiedi di partecipare*.
+ La pagina mostra *Il tuo codice*, 16 caratteri. Daglielo tu a un membro: di persona, in chiamata o con un messaggio dal tuo account. Aiutano *Invia il mio codice* e *Mostra come QR*.
+ Aspetta. Puoi chiudere l'app.

#pair(shot("join", [L'invito.]), shot("join-waiting", [In attesa di approvazione.]))

== Tu approvi
#idx("Approva")

+ Riapri la pagina Condividi. Le domande compaiono sotto *Richieste*; *Controlla le richieste* guarda subito.
+ Inserisci il codice in *Codice della nuova persona*: *Scansiona il codice*, *Incolla* oppure scrivilo.
+ Tocca *Approva* accanto alla richiesta, poi di nuovo *Approva*.

*Risultato:* la nuova persona riceve la lista al prossimo controllo del suo telefono. *Approva* resta grigio finché il codice non corrisponde. Un codice arrivato in una chat di gruppo non prova nulla: chiedi alla persona.

#shot("share-request", [Una richiesta da approvare.])

Non ci sono notifiche. Un membro vede una richiesta solo aprendo l'app. Con l'app chiusa, le modifiche possono arrivare dopo ore. Apri l'app per sincronizzare subito.

= Rimuovere una persona
#idx("Rimuovi un membro")

Può farlo solo chi ha creato la lista.

+ Apri la pagina Condividi e trova la persona sotto *Membri*.
+ Tocca *Rimuovi*. Compaiono le persone che ha aggiunto: spunta *Tieni* per chi resta.
+ Tocca *Rimuovi*.

*Risultato:* gli inviti aperti si chiudono e chi resta riceve una nuova chiave alla prossima apertura dell'app. La persona rimossa conserva la copia sul suo telefono ma non legge le nuove modifiche. Finché ogni altro telefono non è passato alla nuova chiave, può ancora modificare la vecchia copia che quei telefoni usano.

#shot("share-members", [I membri di una lista.])

= Uscire da una lista
#idx("Uscire da una lista")

+ Apri la pagina Condividi e tocca *Esci da questa lista*.
+ Conferma.

*Risultato:* il telefono tiene una copia di sola lettura e cancella le sue chiavi. Per rientrare, un membro deve invitarti. *Elimina questa copia* la toglie.

Chi ha creato la lista non può uscire. Può usare *Elimina lista*, e dopo nessuno potrà più rimuovere persone da quella lista.

= Passare a un nuovo telefono
#idx("Nuovo telefono")

Servono tutti e due i telefoni in mano e una fotocamera sul vecchio. Passano solo le liste condivise; le altre portale con *Salva backup di tutte le liste*.

+ Telefono nuovo: *Impostazioni*, *Ricevi le mie liste*, *Mostra il mio codice*.
+ Telefono vecchio: *Impostazioni*, *Passa a un nuovo telefono*, *Scansiona il codice del nuovo telefono*.
+ Telefono nuovo: *Scansiona il codice del vecchio telefono*, oppure scrivi il *Codice di spostamento*, poi *Sposta qui le liste*.
+ Telefono vecchio: tocca *Controlla di nuovo* finché compare *Fatto*.

*Risultato:* le liste sono solo sul telefono nuovo.

#pair(shot("move-old", [Il telefono vecchio.]), shot("move-new", [Il telefono nuovo.]))

*Attenzione:* usalo solo per un tuo telefono: passa chi sei nella lista e, per il creatore, il diritto di rimuovere persone. Tocca *Annulla lo spostamento* solo se il telefono nuovo mostra un errore. Cancella il vecchio telefono prima di darlo via.

= I relay
#idx("Relay")

Le Impostazioni mostrano i relay usati da questo telefono. *Aggiungi relay* vuole un indirizzo come `relay.example.org` e chiede *Usarlo anche per le liste condivise?*. *Rimuovi* cambia solo l'elenco del tuo telefono, e *Ripristina i suggeriti* riporta i primi quattro.

Per non usare più un relay per una lista, apri la sua pagina Condividi, tocca *Relay di questa lista*, poi *Smetti di usarlo su questo telefono*. I membri che usano solo quel relay non avranno più tue notizie.

Nella pagina Condividi, *Salvato su 1 relay su 4* in ambra significa che meno di 2 relay hanno accettato l'ultimo invio.

== Cosa vede un relay
#idx("Privacy")

Non può leggere il nome della lista, gli elementi, i numeri né i nomi dei membri. Vede il tuo indirizzo internet, quando sincronizzi, la dimensione della lista, il numero dei membri e un nome dall'aspetto casuale per ogni membro e lista. I dati possono restare sui relay anche dopo che hai eliminato una lista. Impostazioni mostra una versione breve di questo testo. Tocca *Testo completo sulla privacy* sotto di essa per leggere tutto il testo.

#shot("settings-privacy", [Il testo sulla privacy.])

= Impostazioni e aiuto
#idx("Vibrazione")
#idx("Manuale")
#idx("Lingua")

L'ingranaggio in alto a destra nella pagina *Liste* apre le *Impostazioni*. Per cambiare la lingua dell'app, tocca *Lingua* e scegli *Lingua del telefono*, *English* o *Italiano*. I nomi di liste, categorie ed elementi restano come li hai scritti.

Nelle *Impostazioni*, *Vibrazione dei pulsanti* toglie la breve vibrazione dei pulsanti. Sotto *Aiuto*, *Mostra il tour* riavvia il tour, mentre *Manuale d’uso* e *Documentazione dell’app* aprono il PDF nel browser. L'app da sé non scarica nulla.

= Aggiornamenti
#idx("Aggiornamenti")

+ Apri *Impostazioni* e tocca *Controlla aggiornamenti*.
+ Se c'è una versione più recente, tocca *Scarica*, poi apri il file e installalo.

*Controlla gli aggiornamenti automaticamente* controlla una volta al giorno, quando apri l'app. È spento finché non lo attivi. Finché è spento, l'app te lo ricorda una volta alla settimana. Le liste restano.

Dopo un aggiornamento l'app mostra una volta le novità. Prima che una versione più nuova apra le tue liste, l'app tiene sul telefono una copia di sicurezza del suo database. Ne tiene al massimo tre, senza il file delle chiavi, ed eliminando una lista le cancella.

= Cosa fare se
#idx("Problemi")

/ Non c'è connessione: Continua a modificare. Le modifiche restano sul telefono e partono quando sei online. Per entrare, approvare e rimuovere serve la connessione.
/ Il codice non corrisponde: L'app dice *Questo codice non corrisponde a nessuna richiesta.* Chiedi alla persona di rileggerlo o rimandarlo. Controllate di usare lo stesso invito confrontando il *Codice della lista*.
/ L'invito è chiuso o scaduto: L'app dice *Questo invito non è più valido* o *Questo invito è scaduto*. Chiedi a un membro di mandartene uno nuovo.
/ Ti dice che non sei un membro: *Non sei nel nuovo elenco dei membri.* Chiedi a un membro di invitarti di nuovo. Le tue modifiche restano sul telefono.
/ Un membro non vede mai le tue modifiche: Se *Ultime notizie* diventa ambra dopo 3 giorni, confrontate *Relay di questa lista*.
/ Hai perso il telefono e non sei il creatore: Installa l'app su un altro telefono e chiedi un invito a un membro. Chi ha creato la lista può togliere la tua vecchia voce. Le liste non condivise tornano solo da un backup.
/ Si è perso il telefono del creatore: Gli altri continuano a usare la lista, ma nessuno può più rimuovere persone. Per ripartire, esportate la lista, importatela e condividete quella nuova.
/ Lo spostamento dice che non è stato spostato nulla: Il codice non corrisponde o una lista non si è potuta verificare. Sul telefono nuovo non è salvato nulla e *Annulla lo spostamento* sul vecchio è sicuro.

#pagebreak()
#heading(numbering: none)[Indice analitico]
#analytical-index()
