#import "index.typ": *
#set document(title: "Grocery List: app documentation", author: "Grocery List", date: none)
#set page(paper: "a4", margin: 2cm, numbering: "1")
#set text(size: 11pt, lang: "en")
#set par(justify: true)
#set heading(numbering: "1.")

#align(center)[
  #v(2cm)
  #text(size: 24pt, weight: "bold")[Grocery List: app documentation]
  #v(0.4cm)
  #text(size: 12pt)[Version 0.3.4 for Android]
  #v(1cm)
]
#outline(title: [Contents], depth: 2)
#pagebreak()

Every page and rule of the app. For steps, see the manual "How to use it". Button names are those of the English version.

= Rules for every page
#idx("Tour")

The *?* button starts a tour of the page's parts. The first start shows a welcome dialog with *Show the tour* and *Start*. The app is in the language chosen under *Language* in *Settings*, by default the phone's (English or Italian), and follows the phone's light or dark theme. On phones the app stays upright when the phone is turned; on tablets and large foldables (600 dp and wider), Android 16 can still turn it. After an update the first start shows once what changed, from the store changelogs packed in the app; a first install shows nothing. Phones without the English or Italian language get English. Touch targets are at least 48 dp; rows and the tick circle are 56 dp.

= Lists
#idx("Lists page")

Parts: every list by name with the number still to buy, *New list*, *Join a list*, *Import file*, *Search*, and the gear at the top right, which opens *Settings*.

Rules: list names have 1 to 100 characters. *New list* starts from the template (preselected) or empty. A list shows whether it is shared, read-only, or no longer yours; a request you sent shows *Waiting for approval* or *Invitation expired*. Holding a list opens its menu without opening the list: the entries of the list menu except *Reorder*, with *Tick all* and *Untick all* only when they change something. A read-only list offers only *Copy list*. A tap still opens the list.

= List
#idx("List")

Parts: categories with their items, tick circle, buy number and stock (with *Inventory* on), *To buy* and *All* filter, *Add item*, *Add category*, *Inventory* button, sync icon (shared lists), *Menu* with *Tick all* and *Untick all*, *Reorder*, *Share*, *Export*, *Copy list*, *Rename*, *Delete list*, and *Search* at the end of the filter row.

Rules:
- Ticking an item marks it bought. With inventory on, one tap adds its buy number (or 1) to the stock at once, with no dialog. On an item still to buy, holding the circle opens *How many did you buy?* for another number. Tapping the circle again puts the item back to buy. While you stay on the same page, that also takes back only the number the tick added. After you leave the page, unticking keeps the stock. The circles in search results work the same way; on the Lists page, the take-back ends when the search closes. With inventory off, one tap only marks the item.
- *Tick all* and *Untick all* in *Menu* act on every item of the list, also on those that *To buy* hides. *Tick all* is shown when an item is still to buy, *Untick all* when an item is ticked; neither is shown on a read-only list. *Untick all* asks for confirmation, says how many items will be marked as not bought, and keeps the stock. *Tick all* without *Inventory* asks for confirmation and says how many items are marked bought. With *Inventory* on, it opens *How many did you buy?* with every item still to buy, each with its number (its buy number, or 1). *Save* ticks the items and adds the numbers to the stock. *Skip* asks whether each buy number is added to the stock (1 where none is set) or nothing is added; the items are ticked in both cases. *Cancel* in the first question changes nothing. *Cancel* in the second question goes back to the first.
- With *Inventory* on, each row shows the buy number and the stock as *3/1* (3 to buy, 1 in stock). Without a buy number it shows *–/1*. The screen reader says both numbers in words; the unit is not shown. With *Inventory* off, a row shows *Buy 3* when it has a buy number, and nothing otherwise.
- *Reorder* shows a grip on every category and item; TalkBack has *Move up*, *Move down*. Items change category in the item editor.
- The sync icon is amber when fewer than 2 relays took the last upload. It opens the Share page.
- *Rename* reaches every member. *Delete list* on a shared list deletes the list and its keys from this phone only; the creator is warned that nobody can remove people afterwards.
- A list is read-only when you left it, while it is moving to a new phone, or when its keys are not on the phone or cannot be read.

*Copy list* asks for a name (suggested: the old one with "copy"). The new list has the same categories, items, order, units and buy numbers; every item is to buy, stock is 0, and it is not shared. A read-only list keeps only this entry in *Menu*.

= Search
#idx("Search")

Finds items by any part of the name, ignoring case and accents, also those that *To buy* hides. It searches all lists from the Lists page and one list from the List page. A result shows the item and its category, on the Lists page also the list. Tapping it opens the list at that item; the tick circle works as on the List page. The typed text is not stored or sent.

= Item editor and category editor
#idx("Item")
#idx("Category")

Item: *Name* (1 to 100 characters), *Category*, *Unit* (optional, up to 20), *To buy*, *Buy number* (optional), *Stock* (inventory on; an empty field changes nothing), *Save*, *Delete*, *Duplicate*. Deleting removes the item for all members. *Duplicate* opens a new item with the same values except the stock, in the same category; nothing is stored before *Save*.

Category: *Name*, *Save*, *Delete*. An empty category is only confirmed. Otherwise you choose *Move the items* (to another category) or *Delete the items too*. If another member adds an item to a deleted category, the category comes back with it.

= Inventory
#idx("Inventory")

One list's items with their stock, unit, minus and plus, and *Back to the list*. Stock is a whole number; it is shown as 0 at lowest. Tapping the number types a correction. Items at 0 show *Out*. When minus reaches 0 the app asks *Put it back on the list?*. With *Inventory* off in Settings, the page and every way to it are hidden and the numbers are kept. The switch is per phone.

= Template
#idx("Template")

Twelve categories at first start. *Add category*, tap to rename or delete, *Reorder*, *Reset to the 12 original names* (your own categories stay if you choose), *Export template*, *Import template*. Changes do not touch existing lists. The template is kept per phone.

= Import
#idx("Import")

Shows the file name, list names and counts. *Create list*, or *Replace template* for a template file, or *Create all lists* for a backup, with *Also replace the template* off by default. *Cancel* changes nothing. An imported list is a new list on this phone, not shared. The import is already done. After you import a list or template, the app asks whether to delete the file: *Delete* removes it, *Keep* leaves it. The question comes only when the storage app allows deleting the file and the file has not changed since it was picked, and never after a backup.

= Settings
#idx("Settings")

Three groups and *About*. *Lists*: *Inventory*, *Template*, *Back up all lists*, *Automatic backup*, *Restore backup*, *Relays* and *Relays used by your shared lists*, *Move to a new phone*, *Receive my lists*. *App*: *Button vibration* (on by default; the drag grip always vibrates), *Language* (*Phone language*, *English*, *Italiano*). *Help*: *Show the tour*, *User manual* (in the app's language), *App documentation*; the last two open the PDF of the installed version in the browser. *About*: the version, *Check for updates*, *Check for updates automatically*, *Releases*, *Open-source licences*, *Privacy*: a short text and the row *Full privacy text*, which opens the full text on its own page.

*Language*: the change shows at once. It covers the texts of the app, dates, the text shown after an update and the manual that *Settings* opens. Names of lists, categories and items stay as written, and a new list from the template takes the names as before. On Android 13 and later the choice is the app language of the phone's settings; on older versions the app keeps it. It is not in a backup file or a shared list.

*Automatic backup*: *Off* (default), *Every day*, *Every week*, *Every month*. You pick one file; each run replaces its content with the same content as *Back up all lists* (no keys, no members, not encrypted). If the picked file already holds a backup with lists, the app asks before the first run whether to replace it. An app without lists never replaces such a file, and Settings says so. Settings shows the last success and the last failure. A run that fails leaves the old content as whole as the system allows and does not stop the app.

= Share
#idx("Share")

The first share asks for *Your name (optional)* and warns that if this phone is lost before a move, nobody can remove people. Then:
- Invitation: *New invitation* (with *For one person only*), QR code, *Send link*, *List code*, expiry after 24 hours, *Close invitation* (creator only).
- *Requests*: name of each person. *Code from the new person* with *Scan code* and *Paste*. *Approve* is enabled only when the code matches that request. *Hide* hides it on this phone. More than 10 requests for one invitation show a flooding notice. The page looks for requests when opened and every 30 seconds while an invitation is open; *Check for requests* looks at once.
- *Members*: name, *Key code*, *Last heard* (amber after more than 3 days), *Added by*, creator mark, phones that have not switched to a new key, *Remove* (creator), *Leave this list* (others).
- *Relays*: *Saved on N of M relays*, *Relays of this list* with the state of each and *Stop using on this phone*.

= Join a list
#idx("Join a list")

Opened by *Join a list* or by an invitation link. Shows the list code and the expiry, never the list name. Without a valid link it offers *Invitation link* (paste) and *Scan QR code*. *Your name* (1 to 40 characters), *Request to join*. While waiting: the 16-character code, *Send my code*, *Show as QR*, *Check again*, *Cancel request*. The page checks every 10 seconds while open. End states: accepted, expired, cancelled on this phone, no longer valid, no relay reached.

= Move to a new phone
#idx("New phone")

Old phone: lists that move and lists that stay, *Back up all lists*, *Scan the code on the new phone*, then the *Move code* as text and QR, *Check again*, *The new phone works: delete here*, *Cancel move* (with a warning; it first looks whether the new phone has finished). New phone: *Show my code*, then *Scan the code of the old phone* or type it, *Move the lists here*, *Stop receiving*. Only shared lists move, all in one go. The old phone stays locked until the new one confirms.

= Scanner
#idx("QR scanner")

Full screen camera with a frame, *Cancel*, *Type or paste instead* (not on the old phone during a move). If the camera is refused, a text field takes its place. Codes are read on the phone.

= Storage and files
#idx("Storage")
#idx("File format")

- Lists: a Room (SQLite) database, version 1, in the app's private storage.
- Member keys and list keys: one key file outside the database, written atomically. A list whose keys are missing is read-only; the app never makes new keys for it.
- Phone settings (inventory, template, relays, update check, and below Android 13 the language): shared preferences.
- Android backup and phone-to-phone transfer exclude all app data.
- Safety copy: before a newer version opens the database, its files are copied to `db-backups` in the app's storage. At most three copies are kept, without the key file. Deleting a list removes them all. A copy that fails is not tried again.

Export, template and backup files are JSON in UTF-8, at most 10 MB, nesting at most 8. Header: `"format": "grocery-list"`, `"version": 1`, `"kind"`: `list`, `template` or `backup`. A list: `name`, `categories` (each `name`, `items`). An item: `name`, `unit` (text or null), `toBuy` (true or false), `buyNumber` (number or null), `stock` (number; can be below 0). A template file has `names`; a backup has `template` and `lists`. Missing or extra keys, a newer version or a number out of range refuse the whole file. The code is `app/src/main/java/app/grocerylist/data/ListFile.kt`.

= Sharing design in short
#idx("Encryption")
#idx("Relays")

Packages under `app/src/main/java/app/grocerylist/`: `crypto` (signatures, key exchange, encryption), `messages` (what goes to relays), `relay` (the connection), `shared` (the list state and merge), `sync` (rounds, sharing, joining, removal, moving).

- Each member of each list has its own secp256k1 key (BIP-340 signatures). The list ID is derived from the creator's key, so the creator cannot be swapped.
- Each list has a symmetric key. The state is compressed and encrypted with AES-256-GCM before upload. Removing a person makes a new key, wrapped with NIP-44 for each member who stays.
- Relays are Nostr relays over `wss`; phones never talk to each other. Events have kind 33217.
- An invitation link holds the list ID, a join secret, the expiry and two relay names. It holds no list key and no list name.
- The 16-character code is a hash of the list ID and the new person's key, so a member approves the person who gave it.
- Merging: each field takes the newest change (a counter, not the clock). Deletion beats editing. Stock counts add up. Two people who each add 2 get +4.
- A round runs 5 seconds after an edit (at most one every 10 seconds per list), when the app comes to the front, on leaving it with unsent changes, and every 15 minutes while a list is shared. Android may delay background work, to once a day for an app not opened for days.

= Limits
#idx("Limits")

#table(columns: (1fr, auto), stroke: 0.5pt + gray,
  [Members of a list], [8],
  [Relays of a list, and of a phone], [8 each],
  [Invitation validity], [24 hours],
  [Names of members], [1 to 40 characters],
  [List, category and item names], [1 to 100 characters],
  [Unit], [20 characters],
  [List size: warning], [39,000 bytes (65 %)],
  [List size: no new items or categories], [48,000 bytes (80 %)],
  [List size: relay limit], [60,000 bytes],
  [Import file], [10 MB],
)

The size is that of one encrypted upload. Deleting items makes room. Each deleted item leaves a small mark, so a list with very many deletions should be exported, imported and shared again.

= Known limits
#idx("Known limits")

- No notifications. With the app closed, changes can take hours.
- How long relays keep data is not known. A change is safe once another member's phone has merged it. A change not yet uploaded is lost if the phone is wiped.
- A relay can delete, hold back or refuse data. The default relays may run the same software, so one fault could hit all.
- When two phones change the same field, one change wins and nobody is told. There is no undo and no history.
- Deleting an item drops changes that others made to it meanwhile.
- Stock shows 0 at lowest. After two people use the last items at once, the true total can be lower than shown; a typed count after unseen purchases adds them on top.
- Members trust each other. A member can rename or delete things, inflate their own counts or add junk. One who changes the app can block all later edits; the creator then starts a new list from an export.
- An invitation for one person only can still let two people in if two members approve at the same moment.
- A removed person can disturb the old copy of phones that have not switched to the new key.
- A lost creator phone means nobody can remove people.
- A copy of an old phone that still holds the keys can act as you. Wipe an old phone before you give it away.
- *Cancel move* leaves a few seconds in which the new phone can still finish; the lists would then be live on two phones.
- Two members with no relay in common receive nothing from each other; the app can only show that someone has been silent.

= Privacy
#idx("Privacy")

No account, ads, analytics or crash reporter, and no developer server. Internet is used for the update check (GitHub) and for shared lists (relays). The camera only reads QR codes. WorkManager adds the permissions for network state, wake lock and start-up.

A relay sees your internet address, when you sync, the size of the list, the number of members and one random-looking name per member and list. Anyone who asks a relay for the stored messages learns the same except the address, and also when the creator last changed the list key, how often, and about how many people are in the list. A holder of an invitation link can read the names of people who ask to join with it. Opening a valid link already contacts the relays named in it and those in your settings. Apart from that, nobody outside the list can read the list name, item names, numbers or member names. A request to delete cannot reach every copy, so encrypted data can stay on relays.

The Join, Share and Move pages are kept out of screenshots and the recent-apps picture. Export and backup files are not encrypted.

#pagebreak()
#heading(numbering: none)[Index]
#analytical-index()
