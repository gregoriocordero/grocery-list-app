#import "index.typ": *
#import "shots.typ" as s
#set document(title: "Grocery List: how to use it", author: "Grocery List", date: none)
#set page(paper: "a4", margin: 2cm, numbering: "1")
#set text(size: 11pt, lang: "en")
#set par(justify: true)
#set heading(numbering: "1.")
#set figure(gap: 0.6em)

#let ready = ("lists", "list", "item-editor", "list-reorder", "inventory", "template", "new-list", "import", "settings", "share-invite", "join", "join-waiting", "share-request", "share-members", "move-old", "move-new", "settings-privacy", "search")
#let shot(name, caption) = s.shot("images/", ready, name, caption)
#let pair = s.pair

#align(center)[
  #v(2cm)
  #text(size: 24pt, weight: "bold")[Grocery List: how to use it]
  #v(0.4cm)
  #text(size: 12pt)[Version 0.3.4 for Android]
  #v(1cm)
]

#outline(title: [Contents], depth: 1)
#pagebreak()

Bold words are buttons and titles on the screen. The *?* button at the top of a page starts a tour of that page. The data in the pictures is made up.

= First list
#idx("List", "make one")

+ Open the app. The first time, tap *Show the tour* or *Start*.
+ Tap *New list*, type a *Name*, choose *Template* or *Empty list* under *Start from*, then tap *Create*.
+ Tap *Add category* if you need another one, then *Add item*.
+ Tap an item to change its *Name*, *Category*, *Unit* or *Buy number*, then tap *Save*.

*Result:* the list shows its categories and items.

#pair(shot("lists", [The Lists page.]), shot("new-list", [A new list.]))
#pair(shot("list", [A list.]), shot("item-editor", [Editing an item.]))

On the Lists page, hold a list to open its menu without opening the list. It has the same entries as inside the list, except *Reorder*: *Tick all* and *Untick all* (each only when it changes something), *Share*, *Export*, *Copy list*, *Rename* and *Delete list*. A read-only list offers only *Copy list*. A tap still opens the list.

To change the order, open *Menu*, tap *Reorder*, drag the grips and tap *Done*. TalkBack users can use *Move up* and *Move down*.

To tick or untick every item at once, open *Menu* and tap *Tick all* or *Untick all*. They work on all items of the list, also those that *To buy* hides, and are not shown on a read-only list. *Untick all* asks for confirmation and does not change the stock. *Tick all* asks for confirmation too, unless *Inventory* is on: then it shows one list, *How many did you buy?*, with every item still to buy, each with its number (its buy number, or 1). *Save* ticks the items and adds the numbers to the stock. *Skip* asks whether to add each buy number to the stock (1 where none is set) or to add nothing. Either way the items are ticked. *Cancel* in the first question changes nothing. *Cancel* in the second question goes back to the first.

#shot("list-reorder", [Reorder mode.])

== Find and copy
#idx("Search")
#idx("Copy")

+ Tap *Search* and type part of a name. On the Lists page it looks in all lists. In a list, the button is next to *To buy* and *All* and looks in that list, also at items that *To buy* hides.
+ Tap a result to see the item in its list, or tap its circle to tick it.
+ To copy a list, open *Menu*, tap *Copy list* and give the copy a name. Its items are all to buy, its stock is 0 and it is not shared. A read-only list can be copied too, and the copy can be edited.
+ To copy an item, open it, tap *Duplicate*, change what you need and tap *Save*.

#shot("search", [Search.])

= Buying
#idx("Buying")

+ Choose *To buy* to see only what is left.
+ Tap the circle next to an item when you have it. With inventory on, its buy number (or 1) goes into the stock at once. To enter another number, hold the circle, type it and tap *Save*.
+ To put it back on the list, tap the circle again. A ticked item stays visible under *To buy* until you tap a filter; after that, choose *All* to find it. While you stay on this page, that takes back only the number the tick added. After you leave the page, unticking keeps the stock.

*Result:* the item leaves the *To buy* view.

With *Inventory* on in Settings, each row shows two numbers, for example *3/1*: 3 to buy, 1 in stock. With no buy number, the row shows a dash: *–/1*. With *Inventory* off, a row shows *Buy 3* when it has a buy number, and nothing otherwise.

= Stock
#idx("Inventory")
#see-also("Stock", "Inventory")

+ In a list, tap the *Inventory* button at the top.
+ Use the minus and plus buttons, or tap the number and type the right one.
+ When minus takes the stock to 0, answer *Put it back on the list?*.
+ Tap *Back to the list*.

*Result:* an item with no stock shows *Out* and stays on the page.

The second number in a row on the List page is this stock.

#shot("inventory", [The Inventory page.])

To stop counting, open *Settings* (the gear at the top right of the *Lists* page) and turn *Inventory* off. The numbers are kept.

= Template
#idx("Template")

The template is the set of categories a new list starts with.

+ Open *Settings*, then *Template*.
+ Tap *Add category*, or tap a category to rename or delete it. *Reorder* changes the order.
+ *Reset to the 12 original names* brings the first names back; choose *Keep my categories* or *Remove my categories*.

*Result:* the next new list uses the new template. Existing lists do not change.

#shot("template", [The Template page.])

= Export and import
#idx("Export")
#idx("Import")

+ In a list, open *Menu* and tap *Export*. Choose where to send the file.
+ To open such a file, tap *Import file* on the Lists page and pick it.
+ Check the names and counts, then tap *Create list*, or *Cancel*.

*Result:* a new list on this phone. It is not shared. Nothing changes before you tap a button.

The import is already done. After *Create list* or *Replace template*, the app asks whether to delete the file. Tap *Delete* or *Keep*. The app asks only when the storage app allows deleting the file and the file has not changed since it was picked, and never after a backup.

*Warning:* the file is not encrypted. Anyone who has it can read the list.

The *Template* page has *Export template* and *Import template*.

#shot("import", [The Import page.])

= Backup and restore
#idx("Backup")
#idx("Restore")

+ Open *Settings*, tap *Back up all lists*, read the warning and tap *Back up*.
+ Keep the file somewhere safe, outside the phone.
+ To restore, tap *Restore backup* and pick the file.
+ Tick *Also replace the template* only if you want the backup's template, then tap *Create all lists*.

*Result:* the lists of the backup are added as new lists. None of your lists is replaced. They are not shared.

*Warning:* the backup is not encrypted. It holds no keys and no members, so it cannot bring a shared list back as shared.

== Automatic backup
#idx("Automatic backup")

+ Open *Settings*. Under *Automatic backup*, next to *Back up all lists*, choose *Every day*, *Every week* or *Every month*.
+ Pick the file once. Each backup replaces what is in it. *Change file* picks another. If the file you pick already holds a backup with lists, the app asks before it replaces it. When there are no lists on the phone, such a backup is left as it is.

*Result:* the same content as *Back up all lists* is written to that file. Settings shows the last backup and the last failed one. It is *Off* until you turn it on. The file is not encrypted.

#shot("settings", [Settings.])

= Share a list
#idx("Share")
#idx("Invitation")
#idx("Join a list")

A shared list is encrypted and passes through relays, free servers run by strangers. The person who shares it first is its creator. A list holds up to 8 members.

== You invite

+ Open the list, then *Menu*, *Share*.
+ Type *Your name (optional)* and tap *Share*.
+ Turn on *For one person only* if you want, and tap *New invitation*.
+ Let the other person scan the QR code, or tap *Send link*. The invitation is valid for 24 hours.

#shot("share-invite", [An invitation.])

== The new person asks to join

+ Scan the QR code from *Join a list* with *Scan QR code*, or open the link. If a web page opens, tap *Open in app*.
+ Type *Your name* and tap *Request to join*.
+ The page shows *Your code*, 16 characters. Give it to a member yourself: in person, on a call, or in a message from your own account. *Send my code* and *Show as QR* help.
+ Wait. You can close the app.

#pair(shot("join", [The invitation.]), shot("join-waiting", [Waiting for approval.]))

== You approve
#idx("Approve")

+ Open the Share page again. Requests appear under *Requests*; *Check for requests* looks now.
+ Enter the code under *Code from the new person*: *Scan code*, *Paste* or type it.
+ Tap *Approve* next to the request, then *Approve* again.

*Result:* the new person gets the list the next time their phone checks. *Approve* stays grey until the code matches. A code from a group chat proves nothing: ask the person.

#shot("share-request", [A request to approve.])

There is no notification. A member sees a request only by opening the app. With the app closed, changes can take hours to arrive. Open the app to sync at once.

= Remove a person
#idx("Remove a member")

Only the creator can do this.

+ Open the Share page and find the person under *Members*.
+ Tap *Remove*. The people that person added are listed: tick *Keep* for those who stay.
+ Tap *Remove*.

*Result:* open invitations close and everyone who stays gets a new key when they next open the app. The removed person keeps the copy on their phone but cannot read new changes. Until every other phone has switched, they can still change the old copy those phones use.

#shot("share-members", [Members of a list.])

= Leave a list
#idx("Leave")

+ Open the Share page and tap *Leave this list*.
+ Confirm.

*Result:* your phone keeps a read-only copy and deletes its keys. To join again, a member must invite you. *Delete this copy* removes it.

The creator cannot leave. They can use *Delete list*, and after that nobody can remove people from the list.

= Move to a new phone
#idx("New phone")
#see-also("Move", "New phone")

You need both phones in your hands, and a camera on the old one. Only shared lists move; take the others with *Back up all lists*.

+ New phone: *Settings*, *Receive my lists*, *Show my code*.
+ Old phone: *Settings*, *Move to a new phone*, *Scan the code on the new phone*.
+ New phone: *Scan the code of the old phone*, or type the *Move code*, then *Move the lists here*.
+ Old phone: tap *Check again* until it shows *Done*.

*Result:* the lists are on the new phone only.

#pair(shot("move-old", [The old phone.]), shot("move-new", [The new phone.]))

*Warning:* use this only for your own phone: it hands over who you are in the list, and for a creator the right to remove people. Tap *Cancel move* only if the new phone shows an error. Wipe the old phone before you give it away.

= Relays
#idx("Relays")

Settings shows the relays this phone uses. *Add relay* takes an address such as `relay.example.org` and asks *Also use it for your shared lists?*. *Remove* changes only your phone's list, and *Reset to suggested* brings the first four back.

To stop using a relay for one list, open its Share page, tap *Relays of this list*, then *Stop using on this phone*. Members who only use that relay will no longer hear from you.

On the Share page, *Saved on 1 of 4 relays* in amber means that fewer than 2 relays took the last upload.

== What a relay sees
#idx("Privacy")

It cannot read the list name, the items, the numbers or the names of members. It does see your internet address, when you sync, the size of the list, the number of members and one random-looking name per member and list. Data can stay on relays after you delete a list. Settings shows a short version of this text. Tap *Full privacy text* under it to read the whole text.

#shot("settings-privacy", [The privacy text.])

= Settings and help
#idx("Vibration")
#idx("Manual")
#idx("Language")

The gear at the top right of the *Lists* page opens *Settings*. To change the language of the app, tap *Language* and choose *Phone language*, *English* or *Italiano*. Names of lists, categories and items stay as you wrote them.

In *Settings*, *Button vibration* turns off the short vibration of the buttons. Under *Help*, *Show the tour* starts the tour again, and *User manual* and *App documentation* open the PDF in your browser. The app itself downloads nothing.

= Updates
#idx("Updates")

+ Open *Settings* and tap *Check for updates*.
+ If there is a newer version, tap *Download*, then open the file and install it.

*Check for updates automatically* checks once a day, when the app opens. It is off until you turn it on. While it is off, the app reminds you once a week. Your lists are kept.

After an update the app shows once what changed. Before a newer version opens your lists, the app keeps a safety copy of its database on the phone. It keeps at most three, without the key file, and deleting a list removes them.

= What if
#idx("Problems")

/ There is no connection: Keep editing. Changes wait on your phone and go out when you are online. Joining, approving and removing need a connection.
/ The code does not match: The app says *This code matches no request.* Ask the person to read or send it again. Check that they are using the same invitation: compare the *List code*.
/ The invitation is closed or expired: The app says *This invitation is no longer valid* or *This invitation has expired*. Ask a member for a new one.
/ You are told you are not a member: *You are not in the new member list.* Ask a member to invite you again. Your changes stay on your phone.
/ A member never sees your changes: If *Last heard* turns amber after 3 days, compare *Relays of this list* with them.
/ You lost your phone and you are not the creator: Install the app on another phone and ask a member for an invitation. The creator can remove your old entry. Lists that were not shared come back only from a backup.
/ The creator's phone is lost: The others keep using the list, but nobody can remove people any more. To start clean, export the list, import it and share the new one.
/ A move says nothing was moved: The code did not match or a list could not be checked. Nothing was stored on the new phone, and *Cancel move* on the old one is safe.

#pagebreak()
#heading(numbering: none)[Index]
#analytical-index()
