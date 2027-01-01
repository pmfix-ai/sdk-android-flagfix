package com.pmfixagency.eloko.android

import android.app.Activity
import android.app.Application
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.pmfixagency.eloko.kotlin.ElokoSurveys
import com.pmfixagency.eloko.kotlin.SurveyAnswer
import com.pmfixagency.eloko.kotlin.SurveyPrompt
import com.pmfixagency.eloko.kotlin.SurveyQuestion
import java.lang.ref.WeakReference
import java.util.concurrent.Executors

/** Textes du dialogue. `forLocale` couvre fr, en et ar ; les autres langues retombent sur fr. */
data class SurveyStrings(
    val next: String,
    val submit: String,
    val close: String,
    val thanks: String,
    val required: String,
    val consent: String,
    val placeholder: String,
    val sending: String,
    val error: String,
    val rtl: Boolean = false,
) {
    companion object {
        fun forLocale(locale: String?): SurveyStrings = when (locale?.take(2)?.lowercase()) {
            "en" -> SurveyStrings(
                "Next", "Send", "Close", "Thanks for your answer!", "This question is required.",
                "I agree that my answer may be used to improve the product.", "Your answer…", "Sending…",
                "Sending failed. Please try again.",
            )
            "ar" -> SurveyStrings(
                "التالي", "إرسال", "إغلاق", "شكرًا على إجابتك!", "هذا السؤال إلزامي.",
                "أوافق على استخدام إجابتي لتحسين المنتج.", "إجابتك…", "جارٍ الإرسال…", "فشل الإرسال. حاول مرة أخرى.",
                rtl = true,
            )
            else -> SurveyStrings(
                "Suivant", "Envoyer", "Fermer", "Merci pour votre réponse !", "Cette question est obligatoire.",
                "J'accepte que ma réponse soit utilisée pour améliorer le produit.", "Votre réponse…", "Envoi…",
                "L'envoi a échoué. Réessayez.",
            )
        }
    }
}

/**
 * Affiche les questionnaires Eloko dans l'activité au premier plan, et passe le nom de l'activité
 * comme écran courant (`setScreen`). Pour des écrans Compose ou des fragments, appeler
 * `surveys.setScreen(...)` soi-même avec `trackActivities = false`.
 */
class ElokoSurveyPresenter(
    private val application: Application,
    private val surveys: ElokoSurveys,
    private val locale: String? = null,
    private val accentColor: Int = Color.parseColor("#4F46E5"),
    private val trackActivities: Boolean = true,
) {
    private val main = Handler(Looper.getMainLooper())
    private var current: WeakReference<Activity>? = null
    private var unsubscribe: (() -> Unit)? = null
    private val callbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) {
            current = WeakReference(activity)
            if (trackActivities) surveys.setScreen(activity.javaClass.simpleName)
        }

        override fun onActivityPaused(activity: Activity) {
            if (current?.get() === activity) current = null
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    fun start() {
        if (unsubscribe != null) return
        application.registerActivityLifecycleCallbacks(callbacks)
        unsubscribe = surveys.onSurvey { prompt ->
            main.post {
                val activity = current?.get()
                if (activity == null || activity.isFinishing) {
                    // Pas d'écran pour l'afficher : on ferme (appel réseau, hors du thread UI).
                    SurveyIO.execute { prompt.dismiss() }
                } else {
                    ElokoSurveyDialog(activity, prompt, SurveyStrings.forLocale(locale), accentColor).show()
                }
            }
        }
    }

    fun stop() {
        unsubscribe?.invoke()
        unsubscribe = null
        application.unregisterActivityLifecycleCallbacks(callbacks)
    }
}

/**
 * Dialogue natif (vues Android, sans ressources XML) : une question par étape, consentement à la
 * dernière étape si la campagne le demande, envoi hors du thread UI.
 */
class ElokoSurveyDialog(
    private val activity: Activity,
    private val prompt: SurveyPrompt,
    private val strings: SurveyStrings,
    private val accent: Int,
) {
    private val dialog = Dialog(activity)
    private val answers = linkedMapOf<String, Any>()
    private val questions = prompt.survey.questions
    private var step = 0
    private var consent = false
    private var finished = false
    private val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val error = TextView(activity).apply {
        setTextColor(Color.parseColor("#B91C1C"))
        visibility = View.GONE
    }
    private val action = Button(activity)

    fun show() {
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(16).toFloat()
            }
        }
        val header = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(activity).apply {
            text = prompt.survey.title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTextColor(Color.parseColor("#111827"))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(Button(activity, null, android.R.attr.borderlessButtonStyle).apply {
            text = "✕"
            contentDescription = strings.close
            setOnClickListener { close(dismissed = true) }
        })
        root.addView(header)
        prompt.survey.description?.let { description ->
            root.addView(TextView(activity).apply { text = description; setTextColor(Color.parseColor("#4B5563")) })
        }
        root.addView(ScrollView(activity).apply { addView(body) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(error)
        action.setTextColor(Color.WHITE)
        action.background = GradientDrawable().apply { setColor(accent); cornerRadius = dp(8).toFloat() }
        action.setOnClickListener { onAction() }
        root.addView(action, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })

        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(root)
        dialog.setCancelable(true)
        dialog.setOnCancelListener { close(dismissed = true) }
        dialog.window?.let { window ->
            window.setBackgroundDrawableResource(android.R.color.transparent)
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
            val position = prompt.survey.position
            window.setGravity(if (position == "CENTER") Gravity.CENTER else Gravity.BOTTOM)
        }
        if (strings.rtl) root.layoutDirection = View.LAYOUT_DIRECTION_RTL
        renderStep()
        dialog.show()
        prompt.shown()
    }

    private fun renderStep() {
        body.removeAllViews()
        error.visibility = View.GONE
        val question = questions[step]
        body.addView(TextView(activity).apply {
            text = if (question.required) "${question.label} *" else question.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(Color.parseColor("#111827"))
            setPadding(0, dp(12), 0, dp(8))
        })
        body.addView(control(question))
        val last = step == questions.lastIndex
        if (last && prompt.survey.consentRequired) {
            body.addView(CheckBox(activity).apply {
                text = strings.consent
                isChecked = consent
                setOnCheckedChangeListener { _, checked -> consent = checked }
            })
        }
        action.text = if (last) strings.submit else strings.next
        action.isEnabled = true
    }

    private fun control(question: SurveyQuestion): View {
        val scale = question.scale
        if (scale != null) {
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            for (value in scale.min..scale.max) {
                row.addView(option(value.toString(), answers[question.id] == value) {
                    answers[question.id] = value
                    renderStep()
                }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(4) })
            }
            val wrap = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            wrap.addView(HorizontalScrollView(activity).apply { addView(row) })
            if (scale.minLabel != null || scale.maxLabel != null) {
                val legend = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                legend.addView(TextView(activity).apply { text = scale.minLabel.orEmpty() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                legend.addView(TextView(activity).apply { text = scale.maxLabel.orEmpty(); gravity = Gravity.END }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                wrap.addView(legend)
            }
            return wrap
        }
        if (question.choices.isNotEmpty()) {
            val multi = question.type == "MULTIPLE_CHOICE"
            val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            @Suppress("UNCHECKED_CAST")
            val selected = when (val current = answers[question.id]) {
                is List<*> -> (current as List<String>).toSet()
                is String -> setOf(current)
                else -> emptySet()
            }
            for (choice in question.choices) {
                list.addView(option(choice.label, choice.id in selected) {
                    if (multi) {
                        val next = selected.toMutableSet()
                        if (!next.add(choice.id)) next.remove(choice.id)
                        if (next.isEmpty()) answers.remove(question.id) else answers[question.id] = next.toList()
                    } else {
                        answers[question.id] = choice.id
                    }
                    renderStep()
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
            }
            return list
        }
        val long = question.type == "LONG_TEXT"
        return EditText(activity).apply {
            hint = strings.placeholder
            setText(answers[question.id] as? String ?: "")
            inputType = InputType.TYPE_CLASS_TEXT or if (long) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0
            minLines = if (long) 3 else 1
            filters = arrayOf(android.text.InputFilter.LengthFilter(if (long) 2000 else 300))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    answers[question.id] = s?.toString().orEmpty()
                }
            })
        }
    }

    private fun option(label: String, selected: Boolean, onClick: () -> Unit): Button =
        Button(activity, null, android.R.attr.borderlessButtonStyle).apply {
            text = label
            isAllCaps = false
            isSelected = selected
            setTextColor(if (selected) Color.WHITE else Color.parseColor("#111827"))
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(if (selected) accent else Color.parseColor("#F3F4F6"))
            }
            contentDescription = if (selected) "$label ✓" else label
            setOnClickListener { onClick() }
        }

    private fun onAction() {
        val question = questions[step]
        if (question.required && ElokoSurveys.isEmptyAnswer(answers[question.id])) {
            error.text = strings.required
            error.visibility = View.VISIBLE
            return
        }
        if (step < questions.lastIndex) {
            step++
            renderStep()
            return
        }
        action.isEnabled = false
        action.text = strings.sending
        val payload = answers.map { (id, value) -> SurveyAnswer(id, value) }
        val accepted = consent
        SurveyIO.execute {
            val result = runCatching { prompt.submit(payload, accepted) }
            activity.runOnUiThread {
                if (result.isSuccess) {
                    finished = true
                    body.removeAllViews()
                    body.addView(TextView(activity).apply {
                        text = strings.thanks
                        setPadding(0, dp(16), 0, dp(16))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                    })
                    action.text = strings.close
                    action.isEnabled = true
                    action.setOnClickListener { dialog.dismiss() }
                } else {
                    error.text = strings.error
                    error.visibility = View.VISIBLE
                    action.text = strings.submit
                    action.isEnabled = true
                }
            }
        }
    }

    private fun close(dismissed: Boolean) {
        if (dismissed && !finished) {
            finished = true
            SurveyIO.execute { prompt.dismiss() }
        }
        if (dialog.isShowing) dialog.dismiss()
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), activity.resources.displayMetrics).toInt()
}

internal val SurveyIO = Executors.newSingleThreadExecutor { runnable ->
    Thread(runnable, "eloko-survey-io").apply { isDaemon = true }
}
