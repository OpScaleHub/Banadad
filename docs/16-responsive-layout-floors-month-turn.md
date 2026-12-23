# 16 — Responsive layout, floors below ground, and the turn of the month (0.13.0)

## Turn of the month

- **Which month a screen shows** is decided in one place, `collectionMonth` (`data/Bills.kt`): the latest
  month that has started and has charges. A prepaid month has them on its first day. Before 0.13.0 the
  «وصول شارژ» card on Home and the default month in the reports were "the latest *closed* month", so a
  month closed early stayed there for the whole of the next one.
- **Older debt is named beside a new month** («بدهی ماه‌های قبل»), because a new month starts at 0%.
- **The "deadline passed" card** (`overdue`) looks at months whose own deadline has passed. It used to look at
  the newest charged month, so it vanished on day 1 of the next month and came back on the 11th.
- **The day moves on while the app stays open.** `AppViewModel.refreshDay` runs on every return to the app and
  once a minute while it is on screen. Before, a prepaid month started only after a restart or a write.
- Months are created one after another from the last one's end, so there is no gap or overlap; creating and
  charging are idempotent (`MonthTurnTest` lives through leap Esfand 1403 and ordinary Esfand 1404 day by day).

## Floors

- A floor is a plain integer in the database, backups and exports: **0 is the ground floor, negative is below
  it**. There is no schema change; old data is already valid.
- Only the wording is presentation (`Fa.floor`): «همکف»، «طبقه منفی ۲»، «طبقه ۳». The minus is a word because a
  sign drifts in right-to-left text. Buildings that number differently can rename units; labels are free text.
- The wizard asks for basements (0 by default) and whether the ground floor has units (off by default), and
  makes units from the lowest floor up (`Floors.generate`). Generated labels: «۲-۱»، «همکف ۱»، «منفی ۱-۲».
- The floor is set with − / + buttons: number keyboards often have no minus key.
- «بر اساس طبقه» gives each unit the number of floors travelled from the entrance: −2 counts as 2, the ground
  floor is exempt. Below-ground floors used to be exempt too. It applies when the button is pressed; stored
  multipliers are not changed.
- A unit added after setup goes next to its floor if the list runs by floor, else to the end.
- Multipliers in the wizard belong to the unit's row. They used to be kept by position, so removing a row gave
  its multiplier to the next unit.

## Layout rules (`ui/Adaptive.kt`)

| Available room | Layout |
|---|---|
| width / font scale < 340dp (small phone, split screen, large text) | amounts, tiles and fields go under each other; the ring sits above its figures; chart amounts become a list |
| up to 599dp | phone layout, tabs at the bottom |
| 600dp and wider (tablet, most phones in landscape) | tabs in a rail at the side; content is a centred column of at most 640dp |

- Room is measured, never the device model. No dependency was added.
- An amount is never cut: `FitText` shrinks it to one line.
- Tab names stop growing at font scale 1.3 and the title bar at 1.5, because Material fixes the height of those bars.
- Rotation, split screen and font changes no longer recreate the activity, so open dialogs keep their content.
  The wizard's rows and typed numbers and dates are also saved for when Android closes the app.
- In a window lower than 480dp with the keyboard open, the title bar and the wizard's heading and buttons hide so
  the field has room; they return when the keyboard closes.
- In the wizard, Back goes one step back, and a disabled «بعدی» says what is missing.

## What was tested

`ResponsiveTest` (emulator only: it changes the display size and deletes the debug app's buildings) opens Home,
Reports, Units, a unit, its edit form, a new expense, More and wizard steps 1, 2 and 4, scrolls through them and fails on
text that is cut, broken inside a word or off the side.

| Window (dp) | Font scale |
|---|---|
| 320×640 | 1.0, 1.3 |
| 360×780 | 1.0, 1.5 |
| 393×850 | 2.0 |
| 780×360 (landscape) | 1.0 |
| 800×1280 (tablet) | 1.3 |
| 1280×800 (tablet, landscape) | 1.0 |

**Not tested:** physical phones of any maker, Android versions other than 14 (API 34), and a TalkBack
walkthrough. Water readings, months, settings, and backup/restore use the same components but are not in the size walk.

## Known limits

- If two or more months are due at once (clock far ahead, or a long absence), Home asks whether the phone's date
  is right before creating and charging them. A clock ahead by less than that still starts one month early.
  Open months can be deleted, which reverses their charge.
