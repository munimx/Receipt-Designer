# Receipt Designer: working requirements

Condensed from the owner's requirements document.
MUST unless marked SHOULD. If a requirement is unclear or impossible, stop and ask; never change it silently.

Offline Android app: design receipts in a spreadsheet-like grid, print on Bluetooth thermal printers.
Preview equals print dot for dot; nothing overflows the paper.

**Fixed.** Kotlin + Jetpack Compose, single module, min API 26. ESC/POS over classic Bluetooth via
ESCPOS-ThermalPrinter-Android. Whole receipt is one 1-bit image; printer fonts/text commands are never used.
Paper 58 mm = 384 dots, 80 mm = 576 dots, 203 dpi; width is a printer setting, any multiple of 8.
**Out of scope.** BLE-only/USB/network printers, accounts, cloud, inventory, payments, POS integration, iOS.

## Layout and rendering: one pure function `render(template, data) -> bitmap + warnings`
- R1 Column widths sum exactly to paperWidth. Resizing a column takes dots from its neighbour. Minimum 8.
- R2 Row height = tallest cell, at least minHeight. Later rows move down.
- R3 Never draw outside a cell's rectangle, including padding and borders.
- R4 wrap breaks at word boundaries; inside a word only if the word is wider than the cell.
- R5 shrink reduces size one dot at a time to minSizeDots, then wraps.
- R6 clip cuts at the cell edge and warns. Money and quantity cells never clip: they shrink, then wrap.
- R7 Same input, same bitmap. Date, time, receipt number are passed in; fonts are bundled.
- R8 Text without anti-aliasing. Images scaled to fit keeping aspect ratio, then dithered. Output pure black/white.
- R9 Urdu and Arabic with correct shaping and right-to-left order.
- R10 QR/barcodes use whole-dot modules. If one cannot fit legibly, block printing and name the cell.
- R11 Missing required field blocks printing. Missing optional field renders empty.

## Screens
- E1 Template list: create, rename, duplicate, delete (with confirmation), import and export as files.
- E2 SHOULD ship starters: shop sale, restaurant bill, simple token.
- E3 Grid editor: spreadsheet-like, drawn to scale, pinch zoom and scrolling.
- E4 Insert, delete, reorder rows and columns; merge and split cells.
- E5 Resize by dragging and by typing an exact dot value.
- E6 Edit every content type and style value for one or many selected cells.
- E7 Undo/redo (at least 50 steps) and autosave.
- E8 Pixel editor for a cell: draw and erase single dots, with zoom.
- P1 Preview is the exact render output, nearest-neighbour scaled.
- P2 Preview updates within 300 ms of an edit for receipts up to 2,000 dots tall.
- P3 Warnings are listed; tapping one selects the cell.
- P4 Stress data: 60-character item name, very large total, 50 items, empty fields.
- F1 Fill form built from the template's fields; add, edit, remove items.
- F2 Preview before printing; copies; reprint of the last 50 receipts.

## Printing and Bluetooth
- B1 Request BLUETOOTH_CONNECT on Android 12+ (BLUETOOTH_SCAN only if scanning); denial has a way to retry.
- B2 List paired devices, remember the chosen printer and its paper width, explain how to pair a new one.
- B3 Send horizontal strips of at most 256 px, no added feed between strips.
- B4 The library must not rescale. Convert strips with EscPosPrinterCommands.bitmapToBytes.
- B5 Print off the main thread, one job at a time, Print disabled while a job runs.
- B6 Clear errors: Bluetooth off, printer unreachable, lost connection. Never auto-retry a partly printed receipt.
- B7 Test print: ruler, edge borders, density blocks.
- B8 SHOULD: settings for end feed and auto-cut.
- B9 Equal blank paper above and below a torn receipt; a button feeds paper only while it is held. (owner, 2026-12-24)
  It starts and stops without a delay, so the app stays connected while a screen with that button is open. (owner, 2026-12-25)
- A finished job is reported as "sent", never "printed".

## Quality
- Packages: model (data, JSON, migration), render (no UI/Bluetooth), printer (PrinterTransport, Bluetooth, fake),
  storage (Room: templates, settings, history), ui (Compose + view models).
- N1 Fully offline, no analytics. N2 Templates and drafts survive restart and rotation.
- N3 Invalid imports are rejected with a message, never a crash; file and image sizes are limited.
- N4 Layout rules covered by unit tests and reference-image tests. N5 SHOULD: UI strings in resources.

## Acceptance
1. Preview and print match on 58 and 80 mm, nothing cut at the edges. *(needs paper)*
2. 50-item receipt has no gaps or seams between strips. *(needs paper)*
3. All stress data renders with no overlap and no clipped money.
4. Mixed English and Urdu is shaped and ordered correctly.
5. Printer switched off mid-job shows an error; app stays usable. *(needs printer)*
6. Exported template renders identically on another phone.

## Answers and decisions
Answered by the owner (2026-12-23): build all steps now and do the real-printer step later (generic 58 mm);
whole rupees only (form refuses paisa, stored as integer paisa, shown without decimals); data is typed in;
the name is Receipt Designer.

First real phones to test the APK (owner, 2026-12-23): OnePlus 7T and Nothing Phone (3a) Pro.
The 7T runs Android 12 (confirmed by the owner); the 3a Pro shipped with Android 15. Both therefore use the
BLUETOOTH_CONNECT prompt. The install-time permission path (Android 8 to 11) has no real test phone, so it is
covered only by tests and the Android 8 emulator. Acceptance 6 can be checked between these two phones.

Filled in where the document is silent:
- Quantity is a whole number, so qty x price is always exact.
- User-defined item keys are Template.fields whose key starts with `item.`.
- Money prints as grouped digits (12,500); the template author types "Rs" where wanted.
- A cell cannot merge across a repeating row.
- Default look of all new receipts (owner, 2026-12-25, from a picture): narrow Inconsolata, called "Receipt" in
  the editor. Templates from before 1.2 keep their font and sizes, except starters that nobody had edited.
- Every receipt has a margin on all four sides (owner, 2026-12-25), 4 mm unless changed under **Paper and margins**.
  Older templates get it too, except those with a barcode, a QR code or a drawing that would no longer fit. The printer test
  page has none, because it shows the edges.
- Text without a size of its own follows the paper (owner, 2026-12-25): 32 letters fit between the margins with up to 3
  columns and 6 more for each further column, at sizes from 34 down to 16. A new column takes an equal share from all others.
- Starters are general, for any shop (owner, 2026-12-25). **Medical store** is the one for a trade, laid out like a pharmacy
  receipt the owner showed, without its phone numbers, remarks, reference, rack number, discount and net total.
- Two templates never get the same name (owner, 2026-12-25): the later one gets a number, as in "Invoice 2". **Duplicate**
  asks for the name first and proposes that one.
- `{items.count}` is the number of different items, not the sum of their quantities.
- Fonts: receipt (Inconsolata), sans, mono, nastaliq (Noto), all bundled and OFL. Characters in no bundled font print as a box and warn.
- A template wider than the printer cannot print; a narrower one prints at the left edge.
- Pictures shrink to fit their cell but never grow, because enlarging makes them coarse on paper.
- A receipt counts as given out once its first copy was sent whole: it then goes into history and its number is used up.
- The blank paper above a receipt is the gap from the print head to the tear bar, which differs by printer. So it is a
  setting (15 mm until measured), and after each receipt the app feeds it twice, or once before a cut.
- Long prints need the app to stay open. Printing on in the background would need a notification and a new permission.
- Text is shaped and drawn by the app's own code (`render/Shaper.kt`, `render/FontFile.kt`), because Android's gives
  different dots on different versions. On Android 8, rows that mix rare Arabic symbols can still come out in another order.
