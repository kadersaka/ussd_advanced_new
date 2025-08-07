package com.phan_tech.ussd_advanced

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import android.telephony.TelephonyManager.UssdResponseCallback
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.annotation.NonNull
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.embedding.engine.plugins.activity.ActivityAware
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import io.flutter.plugin.common.BasicMessageChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.MethodChannel.MethodCallHandler
import io.flutter.plugin.common.MethodChannel.Result
import io.flutter.plugin.common.StringCodec
import java.util.concurrent.CompletableFuture

/** UssdAdvancedPlugin */
class UssdAdvancedPlugin: FlutterPlugin, MethodCallHandler, ActivityAware, BasicMessageChannel.MessageHandler<String?> {
  /// The MethodChannel that will the communication between Flutter and native Android
  ///
  /// This local reference serves to register the plugin with the Flutter Engine and unregister it
  /// when the Flutter Engine is detached from the Activity
  private lateinit var channel : MethodChannel
  private var context: Context? = null
  private var activity: Activity? = null
  private var senderActivity: Activity? = null
  private val ussdApi: USSDApi = USSDController
  private var event: AccessibilityEvent? = null

  private lateinit var basicMessageChannel: BasicMessageChannel<String>

  // ✅ AJOUT: Variables pour la gestion des timeouts et sessions
  private var sessionTimeoutHandler: Handler? = null
  private var messageTimeoutHandler: Handler? = null
  private var isSessionActive = false

  override fun onAttachedToEngine(@NonNull flutterPluginBinding: FlutterPlugin.FlutterPluginBinding) {
    channel = MethodChannel(flutterPluginBinding.binaryMessenger, "method.com.phan_tech/ussd_advanced")
    channel.setMethodCallHandler(this)
    this.context = flutterPluginBinding.applicationContext
    basicMessageChannel = BasicMessageChannel(
      flutterPluginBinding.binaryMessenger,
      "message.com.phan_tech/ussd_advanced",
      StringCodec.INSTANCE
    )
  }

  override fun onAttachedToActivity(binding: ActivityPluginBinding) {
    activity = binding.activity
  }

  override fun onDetachedFromActivity() {
    activity = null
    cleanupTimeouts()
  }

  override fun onDetachedFromActivityForConfigChanges() {
    senderActivity = null
  }

  override fun onReattachedToActivityForConfigChanges(binding: ActivityPluginBinding) {
    senderActivity = binding.activity
  }

  private fun setListener(){
    basicMessageChannel.setMessageHandler(this)
  }

  // ✅ AMÉLIORATION: Méthode onMessage avec timeout et meilleure gestion d'erreur
  override fun onMessage(message: String?, reply: BasicMessageChannel.Reply<String?>) {
    if(message != null && event != null) {
      try {
        // ✅ AJOUT: Timeout pour les messages individuels
        messageTimeoutHandler = Handler(Looper.getMainLooper())
        val timeoutRunnable = Runnable {
          reply.reply("TIMEOUT: Message processing timeout after 30 seconds")
          cleanupMessageTimeout()
        }
        messageTimeoutHandler?.postDelayed(timeoutRunnable, 30000) // 30 secondes

        USSDController.send2(message, event!!) { responseEvent ->
          try {
            // Annuler le timeout
            cleanupMessageTimeout()

            event = AccessibilityEvent.obtain(responseEvent)
            if(responseEvent.text.isNotEmpty()) {
              // ✅ AMÉLIORATION: Nettoyer le texte de réponse
              val cleanResponse = responseEvent.text.joinToString("\n") { text ->
                text.toString().replace(Regex("\\s+"), " ").trim()
              }.replace(Regex("SEND|CANCEL|OK", RegexOption.IGNORE_CASE), "").trim()

              reply.reply(if (cleanResponse.isNotEmpty()) cleanResponse else "Empty response")
            } else {
              reply.reply("No response text")
            }
          } catch (e: Exception) {
            cleanupMessageTimeout()
            reply.reply("ERROR: ${e.message}")
          }
        }
      } catch (e: Exception) {
        cleanupMessageTimeout()
        reply.reply("SEND_ERROR: ${e.message}")
      }
    } else {
      reply.reply("Invalid message or session not active")
    }
  }

  override fun onMethodCall(@NonNull call: MethodCall, @NonNull result: Result) {
    var subscriptionId: Int = 1
    var code: String? = ""

    if(call.method == "sendUssd" || call.method == "sendAdvancedUssd" || call.method == "multisessionUssd") {
      val subscriptionIdInteger = call.argument<Int>("subscriptionId")
        ?: throw RequestParamsException("Incorrect parameter type: `subscriptionId` must be an int")
      subscriptionId = subscriptionIdInteger
      if (subscriptionId < -1 ) {
        throw RequestParamsException("Incorrect parameter value: `subscriptionId` must be >= -1")
      }
      code = call.argument<String>("code")
      if (code == null) {
        throw RequestParamsException("Incorrect parameter type: `code` must be a String")
      }
      if (code.isEmpty()) {
        throw RequestParamsException("Incorrect parameter value: `code` must not be an empty string")
      }
    }

    when (call.method) {
      "hasPermissions" -> {
        result.success(hasPermissions())
      }

      "requestPermissions" -> {
        requestPermissions()
        result.success(null)
      }

      "sendUssd" -> {
        result.success(defaultUssdService(code!!, subscriptionId))
      }

      "sendAdvancedUssd" -> {
        if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          val res = singleSessionUssd(code!!, subscriptionId)
          if(res != null) {
            res.exceptionally { e: Throwable? ->
              if (e is RequestExecutionException) {
                result.error(RequestExecutionException.type, e.message, null)
              } else {
                result.error(RequestExecutionException.type, e?.message, null)
              }
              null
            }.thenAccept(result::success)
          } else {
            result.success(res)
          }
        } else {
          result.success(defaultUssdService(code!!, subscriptionId))
        }
      }

      "multisessionUssd" -> {
        // check permissions
        if(!hasPermissions()) {
          requestPermissions()
          result.success(null)
        } else if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
          multisessionUssd(code!!, subscriptionId, result)
        } else {
          result.success(defaultUssdService(code!!, subscriptionId))
        }
      }

      "multisessionUssdCancel" -> {
        multisessionUssdCancel()
        result.success(null)
      }

      else -> {
        result.notImplemented()
      }
    }
  }

  private fun hasPermissions(): Boolean {
    return !(
            ContextCompat.checkSelfPermission(context!!, android.Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(this.context!!, android.Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED ||
                    !isAccessibilityServiceEnabled(this.context!!)
            )
  }

  private fun requestPermissions() {
    if(!isAccessibilityServiceEnabled(this.context!!)) {
      val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
      intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
      this.context!!.startActivity(intent)
    }

    if (ContextCompat.checkSelfPermission(context!!, android.Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
      if (!ActivityCompat.shouldShowRequestPermissionRationale(activity!!, android.Manifest.permission.CALL_PHONE)) {
        ActivityCompat.requestPermissions(activity!!, arrayOf(android.Manifest.permission.CALL_PHONE), 2)
      }
    }

    if (ContextCompat.checkSelfPermission(this.context!!, android.Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
      if (!ActivityCompat.shouldShowRequestPermissionRationale(activity!!, android.Manifest.permission.READ_PHONE_STATE)) {
        ActivityCompat.requestPermissions(activity!!, arrayOf(android.Manifest.permission.READ_PHONE_STATE), 2)
      }
    }
  }

  override fun onDetachedFromEngine(@NonNull binding: FlutterPlugin.FlutterPluginBinding) {
    channel.setMethodCallHandler(null)
    cleanupTimeouts()
  }

  private class RequestExecutionException internal constructor(override var message: String) : Exception() {
    companion object {
      var type = "ussd_plugin_ussd_execution_failure"
    }
  }

  private class RequestParamsException internal constructor(override var message: String) : Exception() {
    companion object {
      var type = "ussd_plugin_incorrect_parameters"
    }
  }

  // for android 8+
  private fun singleSessionUssd(ussdCode: String, subscriptionId: Int): CompletableFuture<String>? {
    // use default sim
    val _useDefault: Boolean = subscriptionId == -1

    if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      var res: CompletableFuture<String> = CompletableFuture<String>()

      // check permissions
      if (ContextCompat.checkSelfPermission(this.context!!, android.Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
        if (ActivityCompat.shouldShowRequestPermissionRationale(activity!!, android.Manifest.permission.CALL_PHONE)) {
        } else {
          ActivityCompat.requestPermissions(activity!!, arrayOf(android.Manifest.permission.CALL_PHONE), 2)
        }
      }

      // get TelephonyManager
      val tm = this.context!!.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
      val simManager: TelephonyManager = tm.createForSubscriptionId(subscriptionId)

      // callback
      val callback = object : UssdResponseCallback() {
        override fun onReceiveUssdResponse(
          telephonyManager: TelephonyManager, request: String, response: CharSequence
        ) {
          val cleanResponse = response.toString()
            .replace(Regex("\\s+"), " ")
            .trim()
          res.complete(cleanResponse)
        }

        override fun onReceiveUssdResponseFailed(
          telephonyManager: TelephonyManager, request: String, failureCode: Int
        ) {
          when (failureCode) {
            TelephonyManager.USSD_ERROR_SERVICE_UNAVAIL -> {
              res.completeExceptionally(RequestExecutionException("USSD_ERROR_SERVICE_UNAVAIL"))
            }
            TelephonyManager.USSD_RETURN_FAILURE -> {
              res.completeExceptionally(RequestExecutionException("USSD_RETURN_FAILURE"))
            }
            else -> {
              res.completeExceptionally(RequestExecutionException("Unknown USSD error: $failureCode"))
            }
          }
        }
      }

      if(_useDefault) {
        tm.sendUssdRequest(
          ussdCode,
          callback,
          Handler(Looper.getMainLooper())
        )
      } else {
        simManager.sendUssdRequest(
          ussdCode,
          callback,
          Handler(Looper.getMainLooper())
        )
      }

      return res
    } else {
      // if sdk is less than 26
      defaultUssdService(ussdCode, subscriptionId)
      return null
    }
  }

  // ✅ AMÉLIORATION: multisessionUssd avec timeout et gestion d'erreurs
  private fun multisessionUssd(ussdCode: String, subscriptionId: Int, @NonNull result: Result) {
    var slot = subscriptionId
    if(subscriptionId == -1) {
      slot = 0
    }

    // ✅ AJOUT: Marquer la session comme active
    isSessionActive = true

    // ✅ AJOUT: Timeout pour éviter les blocages infinis
    sessionTimeoutHandler = Handler(Looper.getMainLooper())
    val sessionTimeoutRunnable = Runnable {
      try {
        if (isSessionActive) {
          isSessionActive = false
          result.error("TIMEOUT", "USSD session timeout after 120 seconds", null)
          multisessionUssdCancel()
        }
      } catch (e: Exception) {
        // Ignore si déjà terminé
      }
    }

    // Démarrer le timeout de 2 minutes
    sessionTimeoutHandler?.postDelayed(sessionTimeoutRunnable, 120000)

    ussdApi.callUSSDInvoke(activity!!, ussdCode, slot, object : USSDController.CallbackInvoke {

      override fun responseInvoke(ev: AccessibilityEvent) {
        if (!isSessionActive) return // Ignorer si session fermée

        event = AccessibilityEvent.obtain(ev)
        setListener()

        try {
          if(ev.text.isNotEmpty()) {
            // ✅ AMÉLIORATION: Nettoyer le texte de réponse
            val cleanText = ev.text.joinToString("\n") { text ->
              text.toString().replace(Regex("\\s+"), " ").trim()
            }.replace(Regex("SEND|CANCEL|OK", RegexOption.IGNORE_CASE), "").trim()

            result.success(if (cleanText.isNotEmpty()) cleanText else "Empty response")
          } else {
            result.success("No response text")
          }
        } catch (e: Exception) {
          if (isSessionActive) {
            result.error("RESPONSE_ERROR", "Error processing response: ${e.message}", null)
          }
        } finally {
          // ✅ AJOUT: Annuler le timeout de session
          cleanupSessionTimeout()
        }
      }

      override fun over(message: String) {
        try {
          if (!isSessionActive) return // Éviter les doubles appels

          // ✅ AJOUT: Annuler le timeout
          cleanupSessionTimeout()
          isSessionActive = false

          val cleanMessage = message.replace(Regex("\\s+"), " ").trim()
          basicMessageChannel.send(cleanMessage)
          result.success(cleanMessage)
          basicMessageChannel.setMessageHandler(null)
        } catch (e: Exception) {
          if (isSessionActive) {
            result.error("SESSION_END_ERROR", "Error ending session: ${e.message}", null)
            isSessionActive = false
          }
        }
      }

      // ✅ AJOUT: Implémentation des nouvelles méthodes du CallbackInvoke
      override fun onError(errorMessage: String) {
        if (!isSessionActive) return

        cleanupSessionTimeout()
        isSessionActive = false
        result.error("USSD_ERROR", errorMessage, null)
        multisessionUssdCancel()
      }

      override fun onTimeout(timeoutMessage: String) {
        if (!isSessionActive) return

        cleanupSessionTimeout()
        isSessionActive = false
        result.error("USSD_TIMEOUT", timeoutMessage, null)
        multisessionUssdCancel()
      }

      override fun onStepCompleted(step: Int, response: String) {
        // Log pour debugging si nécessaire
      }
    })
  }

  // ✅ AMÉLIORATION: multisessionUssdCancel avec nettoyage complet
  private fun multisessionUssdCancel() {
    try {
      if(event != null) {
        ussdApi.cancel2(event!!)
        event = null
      }
      basicMessageChannel.setMessageHandler(null)
      isSessionActive = false
      cleanupTimeouts()
    } catch (e: Exception) {
      // Ignore les erreurs de nettoyage
    }
  }

  private val simSlotName = arrayOf(
    "extra_asus_dial_use_dualsim",
    "com.android.phone.extra.slot",
    "slot",
    "simslot",
    "sim_slot",
    "subscription",
    "Subscription",
    "phone",
    "com.android.phone.DialingMode",
    "simSlot",
    "slot_id",
    "simId",
    "simnum",
    "phone_type",
    "slotId",
    "slotIdx"
  )

  // multiple for all
  private fun defaultUssdService(ussdCode: String, subscriptionId: Int) {
    if (ContextCompat.checkSelfPermission(this.context!!, android.Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
      if (ActivityCompat.shouldShowRequestPermissionRationale(activity!!, android.Manifest.permission.CALL_PHONE)) {
      } else {
        ActivityCompat.requestPermissions(activity!!, arrayOf(android.Manifest.permission.CALL_PHONE), 2)
      }
    }
    try {
      // use default sim
      val _useDefault: Boolean = subscriptionId == -1

      val sim: Int = subscriptionId - 1
      var number: String = ussdCode
      number = number.replace("#", "%23")
      if (!number.startsWith("tel:")) {
        number = String.format("tel:%s", number)
      }
      val intent = Intent(if (isTelephonyEnabled()) Intent.ACTION_CALL else Intent.ACTION_VIEW)
      intent.data = Uri.parse(number)

      intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

      if(!_useDefault) {
        intent.putExtra("com.android.phone.force.slot", true)
        intent.putExtra("Cdma_Supp", true)

        for (s in simSlotName) intent.putExtra(s, sim)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
          if (ContextCompat.checkSelfPermission(this.context!!, android.Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            if (ActivityCompat.shouldShowRequestPermissionRationale(activity!!, android.Manifest.permission.READ_PHONE_STATE)) {
            } else {
              ActivityCompat.requestPermissions(activity!!, arrayOf(android.Manifest.permission.READ_PHONE_STATE), 2)
            }
          }

          try {
            val telecomManager = this.context!!.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            telecomManager?.let { tm ->
              val phoneAccountHandleList = tm.callCapablePhoneAccounts
              if (phoneAccountHandleList != null && phoneAccountHandleList.isNotEmpty() && sim < phoneAccountHandleList.size) {
                intent.putExtra("android.telecom.extra.PHONE_ACCOUNT_HANDLE", phoneAccountHandleList[sim])
              }
            }
          } catch (e: Exception) {
            // Fallback silencieux pour les anciennes versions ou erreurs TelecomManager
          }
        }
      }

      this.context!!.startActivity(intent)

    } catch (e: Exception) {
      throw e
    }
  }

  private fun isAccessibilityServiceEnabled(context: Context): Boolean {
    var accessibilityEnabled = false
    val service = "com.phan_tech.ussd_advanced.USSDServiceKT"
    val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
    val enabledServices = am.getEnabledAccessibilityServiceList(AccessibilityEvent.TYPES_ALL_MASK)
    for (enabledService in enabledServices) {
      val id = enabledService.id
      if (id.contains(service)) {
        accessibilityEnabled = true
        break
      }
    }
    return accessibilityEnabled
  }

  private fun isTelephonyEnabled(): Boolean {
    val tm = this.context!!.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
    return tm.phoneType != TelephonyManager.PHONE_TYPE_NONE
  }

  // ✅ AJOUT: Méthodes de nettoyage des timeouts
  private fun cleanupTimeouts() {
    cleanupSessionTimeout()
    cleanupMessageTimeout()
  }

  private fun cleanupSessionTimeout() {
    sessionTimeoutHandler?.removeCallbacksAndMessages(null)
    sessionTimeoutHandler = null
  }

  private fun cleanupMessageTimeout() {
    messageTimeoutHandler?.removeCallbacksAndMessages(null)
    messageTimeoutHandler = null
  }

  // ✅ AJOUT: Méthode pour obtenir l'état de la session
  fun getSessionState(): Map<String, Any> {
    return mapOf(
      "isSessionActive" to isSessionActive,
      "hasEvent" to (event != null),
      "hasSessionTimeout" to (sessionTimeoutHandler != null),
      "hasMessageTimeout" to (messageTimeoutHandler != null)
    )
  }
}