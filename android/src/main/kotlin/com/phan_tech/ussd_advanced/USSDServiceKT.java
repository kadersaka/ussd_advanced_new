/*
 * Copyright (c) 2020. BoostTag E.I.R.L. Romell D.Z.
 * All rights reserved
 * porfile.romellfudi.com
 */
package com.phan_tech.ussd_advanced;

import android.accessibilityservice.AccessibilityService;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.annotation.RequiresApi;

import java.util.ArrayList;
import java.util.List;

import io.flutter.Log;

/**
 * AccessibilityService object for ussd dialogs on Android mobile Telcoms
 *
 * @author Romell Dominguez
 * @version 1.1.c 27/09/2018
 * @since 1.0.a
 */
public class USSDServiceKT extends AccessibilityService {

    private static AccessibilityEvent event;

    /**
     * Catch widget by Accessibility, when is showing at mobile display
     *
     * @param event AccessibilityEvent
     */
    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        USSDServiceKT.event = event;
        USSDController ussd = USSDController.INSTANCE;

        if (!ussd.isRunning()) {
            return;
        }

        String response = null;
        if(!event.getText().isEmpty()) {
            List<CharSequence> res = event.getText();
            res.remove("SEND");
            res.remove("CANCEL");
            res.remove("OK");  // ✅ AJOUT: Supprimer aussi "OK"
            response = String.join("\n", res);
        }

        // ✅ CORRECTION PRINCIPALE: Nouvelle logique pour gérer les différents types de fenêtres
        if (isErrorView(event)) {
            // Fenêtre d'erreur - terminer la session
            clickOnButton(event, 0);
            USSDController.callbackInvoke.over(response != null ? response : "Erreur détectée");

        } else if (isInitialLoadingView(event) && notInputText(event)) {
            // Vue de chargement initial - continuer
            clickOnButton(event, 0);
            ussd.stopRunning();
            USSDController.callbackInvoke.over(response != null ? response : "");

        } else if (isUSSDWidget(event)) {

            if (notInputText(event)) {
                // ✅ NOUVELLE LOGIQUE: Distinguer fenêtre finale de confirmation vs fin de session
                if (isFinalConfirmationWindow(response)) {
                    // Fenêtre finale avec confirmation de transaction - renvoyer la réponse
                    if (ussd.getSendType() == true) {
                        ussd.getCallbackMessage().invoke(event);
                    } else {
                        USSDController.callbackInvoke.responseInvoke(event);
                    }
                    // Cliquer sur OK pour fermer
                    clickOnButton(event, 0);

                } else {
                    // Vraie fin de session - terminer
                    clickOnButton(event, 0);
                    ussd.stopRunning();
                    USSDController.callbackInvoke.over(response != null ? response : "");
                }

            } else {
                // Fenêtre avec champ de saisie - traitement normal
                if (ussd.getSendType() == true) {
                    ussd.getCallbackMessage().invoke(event);
                } else {
                    USSDController.callbackInvoke.responseInvoke(event);
                }
            }
        }
    }

    /**
     * ✅ NOUVELLE MÉTHODE: Détecter si c'est une fenêtre finale de confirmation
     * Basé sur le contenu du message
     */
    private boolean isFinalConfirmationWindow(String response) {
        if (response == null || response.isEmpty()) {
            return false;
        }

        String lowerResponse = response.toLowerCase();

        // Mots-clés indiquant une confirmation finale de transaction
        String[] finalConfirmationKeywords = {
                "transaction",
                "depot",
                "transfert",
                "retrait",
                "reussie",
                "effectue",
                "confirme",
                "successful",
                "completed",
                "sent",
                "received",
                "balance",
                "solde",
                // MTN spécifique
                "mobile money",
                "mm",
                // Orange spécifique
                "orange money",
                "om",
                // Moov spécifique
                "moov money"
        };

        // Vérifier si le message contient des mots-clés de confirmation
        for (String keyword : finalConfirmationKeywords) {
            if (lowerResponse.contains(keyword)) {
                return true;
            }
        }

        // Si le message contient des chiffres (montant, numéro) + certains mots
        boolean hasNumbers = response.matches(".*\\d+.*");
        boolean hasConfirmationWords = lowerResponse.contains("confirm") ||
                lowerResponse.contains("fcfa") ||
                lowerResponse.contains("xof") ||
                lowerResponse.contains("pour");

        return hasNumbers && hasConfirmationWords;
    }

    /**
     * ✅ NOUVELLE MÉTHODE: Détecter les vues d'erreur plus précisément
     */
    private boolean isErrorView(AccessibilityEvent event) {
        if (!isUSSDWidget(event) || event.getText().isEmpty()) {
            return false;
        }

        String response = event.getText().get(0).toString().toLowerCase();

        // Mots-clés d'erreur plus spécifiques
        String[] errorKeywords = {
                "problem",
                "problema",
                "error",
                "erreur",
                "échec",
                "failed",
                "invalid",
                "incorrect",
                "insufficient",
                "insuffisant",
                "expired",
                "expire",
                "unavailable",
                "indisponible"
        };

        for (String keyword : errorKeywords) {
            if (response.contains(keyword)) {
                return true;
            }
        }

        return false;
    }

    /**
     * ✅ NOUVELLE MÉTHODE: Détecter les vues de chargement initial
     */
    private boolean isInitialLoadingView(AccessibilityEvent event) {
        if (!isUSSDWidget(event) || event.getText().isEmpty()) {
            return false;
        }

        String response = event.getText().get(0).toString().toLowerCase();

        // Mots-clés de chargement/attente
        String[] loadingKeywords = {
                "espere",
                "waiting",
                "loading",
                "esperando",
                "chargement",
                "patientez"
        };

        for (String keyword : loadingKeywords) {
            if (response.contains(keyword)) {
                return true;
            }
        }

        return false;
    }

    /**
     * Send whatever you want via USSD
     *
     * @param text any string
     */
    public static void send(String text) {
        setTextIntoField(event, text);
        clickOnButton(event, 1);
    }

    public static void send2(String text, AccessibilityEvent ev) {
        setTextIntoField(ev, text);
        clickOnButton(ev, 1);
    }

    /**
     * Dismiss dialog by using first button from USSD Dialog
     */
    public static void cancel() {
        clickOnButton(event, 0);
    }

    public static void cancel2(AccessibilityEvent ev) {
        clickOnButton(ev, 0);
    }

    /**
     * set text into input text at USSD widget
     *
     * @param event AccessibilityEvent
     * @param data  Any String
     */
    private static void setTextIntoField(AccessibilityEvent event, String data) {
        Bundle arguments = new Bundle();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            arguments.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, data);
        }
        for (AccessibilityNodeInfo leaf : getLeaves(event)) {
            if (leaf.getClassName().equals("android.widget.EditText")
                    && !leaf.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)) {
                ClipboardManager clipboardManager = ((ClipboardManager) USSDController
                        .INSTANCE.getContext().getSystemService(Context.CLIPBOARD_SERVICE));
                if (clipboardManager != null) {
                    clipboardManager.setPrimaryClip(ClipData.newPlainText("text", data));
                }
                leaf.performAction(AccessibilityNodeInfo.ACTION_PASTE);
            }
        }
    }

    /**
     * Method evaluate if USSD widget has input text
     *
     * @param event AccessibilityEvent
     * @return boolean has or not input text
     */
    protected static boolean notInputText(AccessibilityEvent event) {
        for (AccessibilityNodeInfo leaf : getLeaves(event))
            if (leaf.getClassName().equals("android.widget.EditText")) return false;
        return true;
    }

    /**
     * The AccessibilityEvent is instance of USSD Widget class
     *
     * @param event AccessibilityEvent
     * @return boolean AccessibilityEvent is USSD
     */
    private boolean isUSSDWidget(AccessibilityEvent event) {
        return (event.getClassName().equals("amigo.app.AmigoAlertDialog")
                || event.getClassName().equals("android.app.AlertDialog")
                || event.getClassName().equals("com.android.phone.oppo.settings.LocalAlertDialog")
                || event.getClassName().equals("com.zte.mifavor.widget.AlertDialog")
                || event.getClassName().equals("color.support.v7.app.AlertDialog"));
    }

    /**
     * ✅ MÉTHODE DÉPRÉCIÉE - Remplacée par isInitialLoadingView()
     * Gardée pour compatibilité
     */
    private boolean LoginView(AccessibilityEvent event) {
        return isInitialLoadingView(event);
    }

    /**
     * ✅ MÉTHODE DÉPRÉCIÉE - Remplacée par isErrorView()
     * Gardée pour compatibilité
     */
    protected boolean problemView(AccessibilityEvent event) {
        return isErrorView(event);
    }

    /**
     * ✅ AMÉLIORATION: click a button using the index with better error handling
     *
     * @param event AccessibilityEvent
     * @param index button's index
     */
    protected static void clickOnButton(AccessibilityEvent event, int index) {
        List<AccessibilityNodeInfo> clickableNodes = new ArrayList<>();

        // Collecter tous les éléments cliquables
        for (AccessibilityNodeInfo leaf : getLeaves(event)) {
            if (leaf.isClickable() ||
                    leaf.getClassName().toString().toLowerCase().contains("button")) {
                clickableNodes.add(leaf);
            }
        }

        // Cliquer sur l'élément à l'index spécifié
        if (index >= 0 && index < clickableNodes.size()) {
            clickableNodes.get(index).performAction(AccessibilityNodeInfo.ACTION_CLICK);
        } else if (!clickableNodes.isEmpty()) {
            // Fallback: cliquer sur le premier élément cliquable
            clickableNodes.get(0).performAction(AccessibilityNodeInfo.ACTION_CLICK);
        }
    }

    private static List<AccessibilityNodeInfo> getLeaves(AccessibilityEvent event) {
        List<AccessibilityNodeInfo> leaves = new ArrayList<>();
        if (event != null && event.getSource() != null) {
            getLeaves(leaves, event.getSource());
        }
        return leaves;
    }

    private static void getLeaves(List<AccessibilityNodeInfo> leaves, AccessibilityNodeInfo node) {
        if (node.getChildCount() == 0) {
            leaves.add(node);
            return;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            getLeaves(leaves, node.getChild(i));
        }
    }

    /**
     * Active when SO interrupt the application
     */
    @Override
    public void onInterrupt() {
        // Log when service is interrupted
    }

    /**
     * Configure accessibility server from Android Operative System
     */
    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
    }
}