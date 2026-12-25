# Phone and printer test

Everything here needs a real phone or printer. Do parts A and B on both phones.

| | OnePlus 7T | Nothing 3a Pro |
|---|---|---|
| A. Phone only | | |
| B. Printer | | |
| C. Between the phones | | |

## A. Phone only
1. Install the APK. Android asks once to allow installs from the app you opened it with.
2. Open **Shop sale**, add two items, tap **Preview**. Text is sharp and nothing is cut off.
3. Tap the pencil on **Shop sale**. Drag a column edge, pinch to zoom, change a text, undo it.
4. Turn the phone sideways while editing. Nothing is lost.
5. Close the app from the recent-apps screen and open it again. Your changes are still there.
6. In the editor, scroll by swiping on the row numbers, then resize a row by dragging the line under its number.
   Both work with a normal finger.
7. Copy `docs/urdu-test.json` to the phone, import it on the first screen (folder icon) and open its preview.
   Have someone who reads Urdu check every line, in both fonts. In part B, print it too.

## B. With the printer
1. Switch the printer on. Pair it in the phone's Bluetooth settings (the PIN is usually 0000 or 1234).
2. In the app open the printer screen (Bluetooth icon). Tap **Allow Bluetooth**, but refuse the first time.
   The app explains why it is needed and offers to try again. Then allow it.
3. Choose the printer and the paper width (58 mm = 384 dots), then tap **Print test page**.
   - Lines run down both the left and the right edge.
   - The last number of the ruler is 384.
   - The slanted lines have no gaps or steps.
4. Print a Shop sale receipt with English and Urdu text. Hold it beside the preview: they match.
5. Print a receipt with about 50 items. There is no gap or seam anywhere, and the end is not missing.
6. Print again and switch the printer off halfway. The app shows an error and still works.
   It never prints again by itself.
7. Switch Bluetooth off and print. The app says that Bluetooth is off.
8. Print 3 copies. Three complete receipts come out.
9. Scan a printed QR code and a printed barcode with a phone.
10. Open the printer cover while a long receipt prints. If it stays on "Sending", tap **Stop printing**.
    Close the cover and print again: it works.
11. Take the battery out in the last centimetres. The app must not say "Sent to printer".
12. After every print, look at the end: no stray character or extra line. (The app sends one empty byte to check the connection.)
13. Print the test page twice, tearing each off at the bar. On the second, the blank strips above and below are the
    same height. If not, measure the top one and enter it under **After each receipt** on the printer screen.
14. Print an **Invoice**. The blank margins left and right are the same, and the amounts line up.
    Then tap its pencil, **Add column**, and print again: the text is smaller and still easy to read.
    Print a **Medical store** receipt too: number, date and time share one line, and the solid lines are unbroken.
15. Open the printer screen and wait five seconds. Hold **Hold to feed paper**: the paper moves at once. Let go: it stops
    within about 1 mm. Hold it for ten seconds too, because a printer that falls behind would run on after a long hold.
    Do the same on the preview screen after printing a receipt. Leave the screen, then check that another phone can connect to the printer.
16. Remove the printer in Bluetooth settings, then pair it again beside the open app (split screen). It appears in the list by itself.

If the end of a long receipt is missing or lines are broken, note the printer's model and which step it was.

## C. Between the phones
Export a template on one phone, send the file to the other and import it there. Both previews look the same.
