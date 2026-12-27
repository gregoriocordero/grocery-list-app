# Changelog

## 0.3.5 (2026-12-27)

- Fixed: on the Lists page, if every item of a list was ticked and you tapped one in the search results, the list opened with "Nothing left to buy." and without that item. Now the item is shown.

## 0.3.4 (2026-12-27)

- With Inventory on, one tap on the circle ticks an item and adds its buy number (or 1) to the stock at once, with no dialog. Hold the circle to enter another number. Tap the circle again while you stay on the same page to put the item back to buy and take back only the number the tick added.
- In the Menu of a list, Tick all and Untick all tick or untick every item at once, after a question. With Inventory on, Tick all first shows every item still to buy with its number; Save adds those numbers to the stock. Skip asks whether to add those numbers to the stock or to add nothing.
- On the Lists page, hold a list to open its menu.
- After you import a list or a template, the app asks whether to delete the file, if the storage app allows deleting it and the file is unchanged since it was picked. Never for a backup.
- The app stays upright when you turn the phone. On tablets and large foldables (600 dp and wider), Android 16 can still turn it.

## 0.3.3 (2026-12-25)

- On the List page, with Inventory on, each row shows the buy number and the stock, like 3/1 (3 to buy, 1 in stock). Without a buy number: –/1.
- Settings shows a short privacy text. Full privacy text opens the whole text on its own page.
- Fixed: after Add category, the new category could stay hidden below the buttons.

## 0.3.2 (2026-12-22)

- Fixed: the categories of a new list made from the template now show at once.

## 0.3.1 (2026-12-22)

- A language choice in Settings: phone language (default), English or Italiano.
- A gear at the top right of the Lists page opens Settings, in place of the button at the bottom.
- Fixed: a join request that was just hidden or approved could show up again on the Share page.

## 0.3.0 (2026-12-22)

- Search for items by name, on the Lists page (all lists) and on the List page.
- Copy a list from its menu, and duplicate an item in the item editor.
- Automatic backup into a file you choose: off (default), every day, week or month.
- A switch for the button vibration, on by default.
- Rows in Settings that open the user manual and the app documentation in the browser.
- Settings now has a Help group for the tour and the manuals.
- What's new, shown once after an update.
- A safety copy of the database inside the app before a newer version opens it. At most three are kept, and deleting a list removes them.
- Fixed: the tour closed when the phone was turned, opening a list could drop an unused invitation to it, the Move pages kept old text after a new start, and the QR code did not fit a sideways screen.

## 0.2.0 (2026-12-22)

- Share a list with other phones, encrypted, through public relays. Invite with a link or a QR code; a member approves each new person with a 16-character code.
- Up to 8 members per list. The creator can remove people; others can leave.
- Move your shared lists to a new phone.
- Relays in Settings.
- The camera permission, for the QR scanner only.
- Background sync while a list is shared, with the permissions that WorkManager adds for it.
- Internet is now used for the relays too, not only for the update check.
- New privacy text in Settings, and manuals in English and Italian.

## 0.1.0 (2026-12-22)

First version.

- Lists with categories and items, a template of twelve categories, the To buy filter and buy numbers.
- Reorder categories and items with a grip.
- Inventory page, which you can turn off in Settings.
- Export a list, import a list file, back up all lists and restore a backup.
- Tours of the main pages, in English and Italian.
- Update check in Settings, by hand or once a day (off by default), with a weekly reminder while it is off.
- No account, no ads and no analytics. The only permission is internet, used only for the update check.
