# Web prompt: P837, the name of the capital the company map opens on

Paste this into a web session (`project-planner-web`). Read in the code on 25 Dec 2026 at rulebook 1.184.0. Looks only; not needed for launch.

**What is different.** With no office address, the iPhone's Company details shows a line such as "Map default: Dublin, Ireland"
(`CompanyDetailsEditView`, `CountryCapitalDirectory.fallbackDescription`). `companyMapCentre` gives the capital's place, not its name, so Android
leaves the line out (known issue #1492) rather than keep a list of its own.

**Please add** to `lib/canonical`, beside `companyMapCentre`:

1. `companyMapDefaultText(country)`: the line as the iPhone writes it, "Map default: <capital>, <country>"; null when no capital is known.
2. Its samples in the parity fixtures: the UK, Ireland, Australia, a country without a capital in the list, and no country.

Then the iPhone reads it in place of its own list, and Android shows the line under Country.

| Factor | What changes |
|---|---|
| Web | One export; the line on its own page if you want it there too |
| iOS | Reads the export in place of `fallbackDescription` |
| Android | Shows the line on Company details |
| Shared rule | One new export and a version bump |
