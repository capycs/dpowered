#!/usr/bin/env python3
"""Build core/src/main/resources/{pokedex.csv,cpm.csv,stardust.csv} from a
Pokemon GO game master dump (PokeMiners/game_masters latest.json).

Usage:
  curl -o /tmp/gm.json https://raw.githubusercontent.com/PokeMiners/game_masters/master/latest/latest.json
  python3 tools/gen_data.py /tmp/gm.json

Only public numbers are extracted: base stats, CP multipliers, stardust costs.
Forms whose stats equal the base form are collapsed into the base entry.
"""
import json
import math
import os
import re
import sys

OUT = os.path.join(os.path.dirname(__file__), "..", "core", "src", "main", "resources")

# Form-name noise that is cosmetic only (costumes, events) — never changes stats.
def pretty(pokemon_id: str) -> str:
    special = {
        "NIDORAN_FEMALE": "Nidoran♀", "NIDORAN_MALE": "Nidoran♂", "MR_MIME": "Mr. Mime",
        "MIME_JR": "Mime Jr.", "MR_RIME": "Mr. Rime", "FARFETCHD": "Farfetch'd",
        "SIRFETCHD": "Sirfetch'd", "HO_OH": "Ho-Oh", "PORYGON_Z": "Porygon-Z",
        "JANGMO_O": "Jangmo-o", "HAKAMO_O": "Hakamo-o", "KOMMO_O": "Kommo-o",
        "TYPE_NULL": "Type: Null", "FLABEBE": "Flabébé",
    }
    if pokemon_id in special:
        return special[pokemon_id]
    return " ".join(p.capitalize() for p in pokemon_id.split("_"))


def main(path: str) -> None:
    gm = json.load(open(path))
    rows = {}  # (dex, pokemonId, formLabel) -> stats
    base = {}  # pokemonId -> (dex, stats)
    for entry in gm:
        m = re.match(r"^V(\d{4})_POKEMON_", entry["templateId"])
        ps = entry.get("data", {}).get("pokemonSettings")
        if not m or not ps or "stats" not in ps:
            continue
        s = ps["stats"]
        if not all(k in s for k in ("baseAttack", "baseDefense", "baseStamina")):
            continue
        dex = int(m.group(1))
        pid = ps["pokemonId"]
        stats = (s["baseAttack"], s["baseDefense"], s["baseStamina"])
        form = ps.get("form")
        if form is None or form == f"{pid}_NORMAL":
            base.setdefault(pid, (dex, stats))
        rows.setdefault((dex, pid, form), stats)

    out = []
    for (dex, pid, form), stats in sorted(rows.items(), key=lambda r: (r[0][0], str(r[0][2]))):
        b = base.get(pid)
        if form is None or form == f"{pid}_NORMAL":
            if b and b[1] == stats and (dex, pid, "") not in [(o[0], o[1], o[2]) for o in out]:
                out.append((dex, pid, "", stats))
            continue
        if b and b[1] == stats:
            continue  # cosmetic form
        label = form[len(pid) + 1:] if form.startswith(pid + "_") else form
        label = {"A": "Armored"}.get(label, label)
        label = " ".join(p.capitalize() for p in label.split("_"))
        same = next((i for i, o in enumerate(out) if o[1] == pid and o[3] == stats), None)
        if same is not None:
            o = out[same]  # same stats as a form already listed: merge the labels
            if o[2]:
                out[same] = (o[0], o[1], f"{o[2]}/{label}", o[3])
            continue
        out.append((dex, pid, label, stats))
    for pid, (dex, stats) in base.items():
        if not any(o[1] == pid and o[2] == "" for o in out):
            out.append((dex, pid, "", stats))
    out.sort(key=lambda o: (o[0], o[2] != "", o[2]))

    os.makedirs(OUT, exist_ok=True)
    with open(os.path.join(OUT, "pokedex.csv"), "w") as f:
        f.write("# dex,id,name,form,baseAttack,baseDefense,baseStamina\n")
        for dex, pid, label, (a, d, s) in out:
            f.write(f"{dex},{pid},{pretty(pid)},{label},{a},{d},{s}\n")

    pl = next(e for e in gm if e["templateId"] == "PLAYER_LEVEL_SETTINGS")["data"]["playerLevel"]
    full = pl["cpMultiplier"]
    max_level = 55
    with open(os.path.join(OUT, "cpm.csv"), "w") as f:
        f.write("# level,cpMultiplier (half levels interpolated in CP^2 space)\n")
        for i in range(max_level):
            lvl = i + 1
            f.write(f"{lvl},{full[i]!r}\n")
            if lvl < max_level:
                half = math.sqrt((full[i] ** 2 + full[i + 1] ** 2) / 2)
                f.write(f"{lvl + 0.5},{half!r}\n")

    up = next(e for e in gm if e["templateId"] == "POKEMON_UPGRADE_SETTINGS")["data"]["pokemonUpgrades"]
    with open(os.path.join(OUT, "stardust.csv"), "w") as f:
        f.write("# fullLevel,stardust cost to power up from that level (and its .5)\n")
        for i, cost in enumerate(up["stardustCost"]):
            f.write(f"{i + 1},{cost}\n")
    print(f"pokedex rows: {len(out)}")


if __name__ == "__main__":
    main(sys.argv[1])
