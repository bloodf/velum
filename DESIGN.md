# Velum — Design System

## Visual Direction
Flat, monochrome editorial UI grounded in paper-white (`#F9F9F9` / `#FFFFFF`) and charcoal (`#121212` / `#1C1C1E`), inspired by precision audio hardware and print typography. Color is reserved for status semantics and restrained AI accents (`aiPurple` / `aiCyan`).

## Colors
- **Light (`LightVelumColors`)**: `bg #F9F9F9`, `surface #FFFFFF`, `surfaceVariant #F2F2F7`, `accentSubtle #EEEEF3`, `ink #000000`, `inkSecondary #6C6C70` (≥4.5:1 AA), `divider #E5E5EA`, `black #000000` / `onBlack #FFFFFF`, `destructive #C81E1E`, `positive #157347`, `caution #9A3412`, `warningContainer #FFF7ED` / `onWarningContainer #9A3412`, `aiPurple #8B5CF6`, `aiCyan #22D3EE`.
- **Dark (`DarkVelumColors`)**: `bg #121212`, `surface #1C1C1E`, `surfaceElevated #242426`, `surfaceVariant #2C2C2E`, `accentSubtle #2C2C30`, `ink #F5F5F7`, `inkSecondary #AEAEB2` (≥4.5:1 AA), `divider #38383A`, `black #F5F5F7` / `onBlack #121212`, `destructive #FF6961`, `positive #4ADE80`, `caution #FFB74A`, `warningContainer #3B2A1A` / `onWarningContainer #FFB74A`, `aiPurple #A78BFA`, `aiCyan #67E8F9`.

## Shapes (`VelumShapes`)
`Badge` 8dp · `Input` 10dp · `Control` 12dp · `Card` 16dp · `Pill` 20dp · `Sheet` 20dp.

## Typography
Bundled SIL OFL-1.1 brand fonts in `composeApp/src/commonMain/composeResources/font/` (matching `website/`):
- **Inter Tight** (`400/500/600/700`): UI, headings, body copy.
- **IBM Plex Mono** (`400/500`, `tnum`): timestamps, durations, file sizes, model IDs, API URLs, pairing codes.
- **Instrument Serif** (`400`): editorial pull quotes & accents.

Scale (`sp` throughout for Android font-scale & iOS Dynamic Type; zero `FontWeight.Thin`):
- `displayLarge` 32/38 SemiBold `-0.6sp` | `displayMedium` 28/34 SemiBold `-0.5sp`
- `headlineLarge` 24/30 SemiBold `-0.4sp` | `headlineMedium` 22/28 SemiBold `-0.3sp` | `headlineSmall` 20/26 SemiBold `-0.2sp`
- `titleLarge` 18/24 SemiBold `-0.2sp` | `titleMedium` 16/22 SemiBold `-0.1sp` | `titleSmall` 14/20 SemiBold `0sp`
- `bodyLarge` 16/24 (`25sp` dark, `+0.15sp` dark) Normal | `bodyMedium` 14/21 (`22sp` dark, `+0.15sp` dark) Normal | `bodySmall` 13/18 `+0.1sp` Normal
- `labelLarge` 15/20 SemiBold | `labelMedium` 13/16 `+0.15sp` Medium | `labelSmall` 12/16 `+0.8sp` SemiBold
- `velumType()`: `monoMeta` 12/16 `tnum`, `monoLabel` 13/18 Medium `tnum`, `monoTimer` 24/28 Medium `-0.3sp` `tnum`, `editorialQuote` 20/28 Instrument Serif.

Dark-mode halation compensation: `bodyLarge` and `bodyMedium` add `+1.sp` line height and `+0.15.sp` tracking on charcoal backgrounds.

## Components
- **Buttons**: `BlackButton` (filled primary CTA, `labelLarge`), `OutlineButton` / `OutlineActionButton` (hairline 1dp border, `labelLarge`). Minimum touch target 48dp Android / 44pt iOS.
- **Chrome**: `ScreenTopBar` (`titleLarge`), `SectionLabel` (`labelSmall`, uppercase), `SuggestionChip` & `ModePill` (`labelMedium`), `VelumCard` (1dp `divider` border on `surface`), `ChevronRow` (`titleMedium` + `bodyMedium`).
- **Motion & A11y**: Honor `Motion.reduceMotion()`. Never attach `graphicsLayer` after `clickable` on `BlackButton`, `OutlineButton`, or `TabIcon` (R8 semantics node stability).
