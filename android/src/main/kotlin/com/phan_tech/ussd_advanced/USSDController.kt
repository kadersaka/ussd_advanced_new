/*
 * Copyright (c) 2020. BoostTag E.I.R.L. Romell D.Z.
 * All rights reserved
 * porfile.romellfudi.com
 */

/**
 * BoostTag E.I.R.L. All Copyright Reserved
 * www.boosttag.com
 */
package com.phan_tech.ussd_advanced

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.annotation.RequiresApi

/**
 * @author Romell Dominguez
 * @version 1.1.i 2019/04/18
 * @since 1.1.i
 */

// ✅ AMÉLIORATION: Mots-clés plus complets et organisés
val mapM = hashMapOf(
    "KEY_LOGIN" to listOf("espere", "waiting", "loading", "esperando", "chargement", "patientez"),
    "KEY_ERROR" to listOf("problema", "problem", "error", "erreur", "échec", "failed", "invalid", "incorrect", "insufficient", "insuffisant", "expired", "expire", "unavailable", "indisponible")
)

@SuppressLint("StaticFieldLeak")
object USSDController : USSDInterface, USSDApi {

    internal const val KEY_LOGIN = "KEY_LOGIN"
    internal const val KEY_ERROR = "KEY_ERROR"

    private val simSlotName = arrayOf("extra_asus_dial_use_dualsim",
        "com.android.phone.extra.slot", "slot", "simslot", "sim_slot", "subscription",
        "Subscription", "phone", "com.android.phone.DialingMode", "simSlot", "slot_id",
        "simId", "simnum", "phone_type", "slotId", "slotIdx")

    lateinit var context: Context
        private set

    var map: HashMap<String, List<String>> = mapM
        private set

    lateinit var callbackInvoke: CallbackInvoke

    var callbackMessage: ((AccessibilityEvent) -> Unit)? = null
        private set

    var isRunning: Boolean? = false
        private set

    var sendType: Boolean? = false
        private set

    private var ussdInterface: USSDInterface? = null

    // ✅ AJOUT: Variables pour le debugging et tracking
    private var currentStep: Int = 0
    private var sessionStartTime: Long = 0

    init {
        ussdInterface = this
    }

    /**
     * Invoke a dial-up calling a ussd number
     *
     * @param ussdPhoneNumber ussd number
     * @param callbackInvoke  a listener object as to return answer
     */
    override fun callUSSDInvoke(context: Context, ussdPhoneNumber: String,
                                callbackInvoke: CallbackInvoke) {
        this.context = context
        callUSSDInvoke(this.context, ussdPhoneNumber, 0, callbackInvoke)
    }

    /**
     * ✅ AMÉLIORATION: Invoke a dial-up calling a ussd number with enhanced error handling
     */
    @SuppressLint("MissingPermission")
    override fun callUSSDInvoke(context: Context, ussdPhoneNumber: String, simSlot: Int,
                                callbackInvoke: CallbackInvoke) {
        sendType = false
        this.context = context
        this.callbackInvoke = callbackInvoke

        // ✅ AJOUT: Réinitialiser les compteurs
        currentStep = 0
        sessionStartTime = System.currentTimeMillis()

        if (verifyAccessibilityAccess(this.context)) {
            dialUp(ussdPhoneNumber, simSlot)
        } else {
            this.callbackInvoke.over("Check your accessibility service - not enabled")
        }
    }

    private fun dialUp(ussdPhoneNumber: String, simSlot: Int) {
        when {
            !map.containsKey(KEY_LOGIN) || !map.containsKey(KEY_ERROR) ->
                callbackInvoke.over("Bad Mapping structure")
            ussdPhoneNumber.isEmpty() -> callbackInvoke.over("Bad ussd number")
            else -> {
                val phone = Uri.encode("#")?.let {
                    ussdPhoneNumber.replace("#", it)
                }
                isRunning = true
                context.startActivity(getActionCallIntent(Uri.parse("tel:$phone"), simSlot))
            }
        }
    }

    /**
     * get action call Intent
     * url: https://stackoverflow.com/questions/25524476/make-call-using-a-specified-sim-in-a-dual-sim-device
     *
     * @param uri     parsed uri to call
     * @param simSlot simSlot number to use
     */
    @SuppressLint("MissingPermission")
    private fun getActionCallIntent(uri: Uri?, simSlot: Int): Intent {
        return Intent(Intent.ACTION_CALL, uri).apply {
            simSlotName.map { sim -> putExtra(sim, simSlot) }
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
            putExtra("com.android.phone.force.slot", true)
            putExtra("Cdma_Supp", true)

            // ✅ CORRECTION: Vérifier l'API level avant d'utiliser TelecomManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                try {
                    val telecomManager = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                    telecomManager?.let { tm ->
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            val handles = tm.callCapablePhoneAccounts
                            if (handles != null && handles.size > simSlot) {
                                putExtra("android.telecom.extra.PHONE_ACCOUNT_HANDLE", handles[simSlot])
                            }
                        }
                    }
                } catch (e: Exception) {
                    // Fallback: ignore TelecomManager sur les anciennes versions ou en cas d'erreur
                }
            }
        }
    }

    /**
     * The aim of this function is to send text via [android.widget.EditText]
     */
    override fun sendData(text: String) = USSDServiceKT.send(text)
    override fun sendData2(text: String, event: AccessibilityEvent) = USSDServiceKT.send2(text, event)

    override fun stopRunning() {
        isRunning = false
        // ✅ AJOUT: Nettoyer les variables de tracking
        currentStep = 0
        sessionStartTime = 0
    }

    /**
     * ✅ AMÉLIORATION: The aim of this is to send text with better callback management
     */
    override fun send(text: String, callbackMessage: (AccessibilityEvent) -> Unit) {
        this.callbackMessage = callbackMessage
        sendType = true
        currentStep++
        ussdInterface?.sendData(text)
    }

    override fun send2(text: String, event: AccessibilityEvent, callbackMessage: (AccessibilityEvent) -> Unit) {
        this.callbackMessage = callbackMessage
        sendType = true
        currentStep++
        ussdInterface?.sendData2(text, event)
    }

    /**
     * Cancel the USSD flow in processing
     */
    override fun cancel() = USSDServiceKT.cancel()
    override fun cancel2(event: AccessibilityEvent) = USSDServiceKT.cancel2(event)

    /**
     * ✅ AMÉLIORATION: Interface callback with enhanced methods
     */
    interface CallbackInvoke {
        fun responseInvoke(event: AccessibilityEvent)
        fun over(message: String)

        // ✅ AJOUT: Méthodes optionnelles pour un meilleur contrôle
        fun onError(errorMessage: String) {
            over("Error: $errorMessage")
        }

        fun onTimeout(timeoutMessage: String) {
            over("Timeout: $timeoutMessage")
        }

        fun onStepCompleted(step: Int, response: String) {
            // Override si nécessaire pour tracker les étapes
        }
    }

    /**
     * The aim of this is to check whether accessibility is enabled or not
     * @param[context] The application context
     * @return The enable value of the accessibility
     */
    override fun verifyAccessibilityAccess(context: Context): Boolean =
        isAccessibilityServicesEnable(context).also {
            if (!it) openSettingsAccessibility(context as Activity)
        }

    private fun openSettingsAccessibility(activity: Activity) {
        activity.startActivityForResult(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), 1)
    }

    /**
     * ✅ AMÉLIORATION: Better accessibility service detection
     */
    private fun isAccessibilityServicesEnable(context: Context): Boolean {
        val accessibilityManager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            ?: return false

        val packageName = context.packageName
        val serviceName = "$packageName.USSDServiceKT"

        return try {
            // Vérifier si l'accessibilité est activée
            val isAccessibilityEnabled = android.provider.Settings.Secure.getInt(
                context.contentResolver,
                android.provider.Settings.Secure.ACCESSIBILITY_ENABLED
            ) == 1

            if (!isAccessibilityEnabled) return false

            // Vérifier si notre service spécifique est activé
            val enabledServices = android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            )

            enabledServices?.contains(serviceName) ?: false

        } catch (e: Exception) {
            // Fallback vers l'ancienne méthode
            accessibilityManager.installedAccessibilityServiceList.any { service ->
                service.id.contains(packageName)
            }
        }
    }

    // ✅ AJOUT: Méthodes utilitaires pour le debugging
    fun getCurrentStep(): Int = currentStep

    fun getSessionDuration(): Long = if (sessionStartTime > 0) {
        System.currentTimeMillis() - sessionStartTime
    } else 0

    fun isSessionActive(): Boolean = isRunning == true

    fun getDebugInfo(): Map<String, Any> {
        return mapOf(
            "isRunning" to (isRunning ?: false),
            "sendType" to (sendType ?: false),
            "currentStep" to currentStep,
            "sessionDuration" to getSessionDuration(),
            "hasCallbackMessage" to (callbackMessage != null),
            "contextInitialized" to this::context.isInitialized
        )
    }

    // ✅ AJOUT: Méthodes pour forcer le nettoyage en cas de problème
    fun forceStop() {
        isRunning = false
        sendType = false
        currentStep = 0
        sessionStartTime = 0
        callbackMessage = null
    }

    fun resetSession() {
        currentStep = 0
        sessionStartTime = System.currentTimeMillis()
        sendType = false
    }
}