package dev.ivtracker

import android.content.Context
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import dev.ivtracker.core.Appraisal
import dev.ivtracker.core.IvCalculator
import dev.ivtracker.core.IvQuery
import dev.ivtracker.core.IvResult
import dev.ivtracker.core.Origin
import dev.ivtracker.core.ScreenReading
import dev.ivtracker.core.Species
import dev.ivtracker.core.TrackedPokemon

/**
 * The IV form + results. Built in code so the same view works inside the
 * activity (manual entry) and inside the overlay window over the game.
 */
class IvPanel(
    private val context: Context,
    private val app: IvApp,
    private val onClose: (() -> Unit)? = null,
    private val onSaved: (() -> Unit)? = null,
) {
    private val speciesByLabel: Map<String, Species> = app.pokedex.all.associateBy { it.displayName }

    private val speciesInput = AutoCompleteTextView(context).apply {
        hint = "Species (type to search)"
        threshold = 1
        setSingleLine()
        setAdapter(ArrayAdapter(context, android.R.layout.simple_dropdown_item_1line, speciesByLabel.keys.toList()))
    }
    private val candidatesRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    private val cpInput = numberField("CP")
    private val hpInput = numberField("Max HP")
    private val dustInput = numberField("Power-up stardust (optional)")

    private val lucky = CheckBox(context).apply { text = "Lucky" }
    private val shadow = CheckBox(context).apply { text = "Shadow" }
    private val purified = CheckBox(context).apply { text = "Purified" }
    private val buddy = CheckBox(context).apply { text = "Best Buddy" }
    private val unpowered = CheckBox(context).apply { text = "Never powered up" }

    private val origins = listOf(
        "Origin: unknown" to Origin.UNKNOWN,
        "Wild catch" to Origin.WILD,
        "Wild, weather boosted" to Origin.WILD_WEATHER_BOOSTED,
        "Hatched" to Origin.HATCHED,
        "Raid / research" to Origin.RAID_OR_RESEARCH,
        "Trade: good friend" to Origin.TRADED_GOOD,
        "Trade: great friend" to Origin.TRADED_GREAT,
        "Trade: ultra friend" to Origin.TRADED_ULTRA,
        "Trade: best friend" to Origin.TRADED_BEST,
    )
    private val origin = spinner(origins.map { it.first })

    private val starOptions = listOf("Appraisal: any", "0 stars", "1 star", "2 stars", "3 stars", "3 stars, red (15/15/15)")
    private val stars = spinner(starOptions)

    private val barOptions: List<Pair<String, IntRange>> =
        listOf("any" to 0..15) +
            (0..3).map { seg -> Appraisal.barRange(seg).let { r -> (if (r.first == r.last) "${r.first} (red)" else "${r.first}–${r.last}") to r } } +
            (0..15).map { "= $it" to it..it }
    private val atkBar = spinner(barOptions.map { "Atk " + it.first })
    private val defBar = spinner(barOptions.map { "Def " + it.first })
    private val staBar = spinner(barOptions.map { "HP " + it.first })

    private val resultText = TextView(context).apply {
        typeface = Typeface.MONOSPACE
        textSize = 13f
        setPadding(0, dp(8), 0, dp(8))
        setTextIsSelectable(true)
    }
    private val saveButton = Button(context).apply { text = "Save" }

    private var lastResult: IvResult? = null
    private var suppress = false

    /** The form itself, for embedding in a screen that already scrolls. */
    val content: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(speciesInput, match())
        addView(HorizontalScrollView(context).apply { addView(candidatesRow) }, match())
        addView(row(cpInput, hpInput))
        addView(dustInput, match())
        addView(row(lucky, shadow, purified))
        addView(row(buddy, unpowered))
        addView(origin, match())
        addView(stars, match())
        addView(row(atkBar, defBar, staBar))
        addView(resultText, match())
        addView(
            row(
                saveButton,
                Button(context).apply { text = if (onClose != null) "Close" else "Clear"; setOnClickListener { onClose?.invoke() ?: clear() } },
            ),
        )
    }

    /** The form in its own ScrollView, for the overlay window. */
    val view: View = ScrollView(context).apply {
        val pad = dp(12)
        setPadding(pad, pad, pad, pad)
        addView(content)
    }

    init {
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = recalc()
        }
        listOf(speciesInput, cpInput, hpInput, dustInput).forEach { it.addTextChangedListener(watcher) }
        listOf(lucky, shadow, purified, buddy, unpowered).forEach { cb -> cb.setOnCheckedChangeListener { _, _ -> recalc() } }
        listOf(origin, stars, atkBar, defBar, staBar).forEach { sp ->
            sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, v: View?, position: Int, id: Long) = recalc()
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }
        saveButton.setOnClickListener { save() }
        recalc()
    }

    /** Pre-fill from an OCR reading; anything OCR missed stays empty for the user. */
    fun fill(reading: ScreenReading) {
        suppress = true
        clear()
        reading.cp?.let { cpInput.setText(it.toString()) }
        reading.hp?.let { hpInput.setText(it.toString()) }
        reading.stardust?.let { dustInput.setText(it.toString()) }
        reading.speciesCandidates.firstOrNull()?.let { speciesInput.setText(it.displayName, false) }
        candidatesRow.removeAllViews()
        reading.speciesCandidates.take(8).forEach { sp ->
            candidatesRow.addView(
                Button(context, null, android.R.attr.buttonStyleSmall).apply {
                    text = sp.displayName
                    isAllCaps = false
                    setOnClickListener { speciesInput.setText(sp.displayName, false) }
                },
            )
        }
        suppress = false
        recalc()
        if (reading.cp == null || reading.hp == null || reading.speciesCandidates.isEmpty()) {
            Toast.makeText(context, "Couldn't read everything - fill in the blanks", Toast.LENGTH_SHORT).show()
        }
    }

    fun clear() {
        val was = suppress
        suppress = true
        listOf(speciesInput, cpInput, hpInput, dustInput).forEach { it.text.clear() }
        listOf(lucky, shadow, purified, buddy, unpowered).forEach { it.isChecked = false }
        listOf(origin, stars, atkBar, defBar, staBar).forEach { it.setSelection(0) }
        candidatesRow.removeAllViews()
        suppress = was
        recalc()
    }

    private fun currentSpecies(): Species? {
        val text = speciesInput.text.toString().trim()
        return speciesByLabel[text] ?: app.pokedex.byName(text).firstOrNull()
    }

    private fun recalc() {
        if (suppress) return
        lastResult = null
        saveButton.isEnabled = false
        val species = currentSpecies()
        val cp = cpInput.text.toString().toIntOrNull()
        val hp = hpInput.text.toString().toIntOrNull()
        if (species == null || cp == null || hp == null) {
            resultText.text = "Enter species, CP and max HP (or tap the bubble over the game)."
            return
        }
        val starIdx = stars.selectedItemPosition
        val appraisal = Appraisal(
            stars = if (starIdx in 1..4) starIdx - 1 else null,
            perfect = starIdx == 5,
            attack = barOptions[atkBar.selectedItemPosition].second,
            defense = barOptions[defBar.selectedItemPosition].second,
            stamina = barOptions[staBar.selectedItemPosition].second,
        )
        val query = IvQuery(
            species = species,
            cp = cp,
            hp = hp,
            stardust = dustInput.text.toString().toIntOrNull(),
            lucky = lucky.isChecked,
            shadow = shadow.isChecked,
            purified = purified.isChecked,
            bestBuddy = buddy.isChecked,
            origin = origins[origin.selectedItemPosition].second,
            appraisal = appraisal,
            trainerLevel = app.trainerLevel,
            wholeLevelsOnly = unpowered.isChecked,
        )
        val result = IvCalculator.calculate(query)
        resultText.text = buildString {
            appendLine(species.displayName + "  (base ${species.baseAttack}/${species.baseDefense}/${species.baseStamina})")
            appendLine(result.summary())
            if (!result.isEmpty) {
                appendLine()
                appendLine("Atk/Def/HP     IV%   Level")
                result.sorted.take(12).forEach { m ->
                    appendLine("%-12s %5.1f   %s".format("${m.ivs}", m.ivs.percent, IvResult.fmtLevel(m.level)))
                }
                if (result.matches.size > 12) appendLine("+${result.matches.size - 12} more. Add stardust or appraisal to narrow it.")
            }
        }
        if (!result.isEmpty) {
            lastResult = result
            saveButton.isEnabled = true
        }
    }

    private fun save() {
        val result = lastResult ?: return
        app.store.add(TrackedPokemon.fromResult(result, System.currentTimeMillis()))
        Toast.makeText(context, "Saved ${result.query.species.displayName}", Toast.LENGTH_SHORT).show()
        onSaved?.invoke()
    }

    private fun numberField(hintText: String) = EditText(context).apply {
        hint = hintText
        inputType = InputType.TYPE_CLASS_NUMBER
        setSingleLine()
    }

    private fun spinner(items: List<String>) = Spinner(context, Spinner.MODE_DROPDOWN).apply {
        adapter = ArrayAdapter(context, android.R.layout.simple_spinner_item, items).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
    }

    private fun row(vararg views: View) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEach { addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)) }
    }

    private fun match() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()
}
