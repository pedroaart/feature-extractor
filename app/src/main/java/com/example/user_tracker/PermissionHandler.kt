package com.example.user_tracker

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

object PermissionHandler {

    /**
     * Lista de permissões essenciais para o funcionamento básico do app
     */
    fun getEssentialPermissions(): Array<String> {
        val permissions = mutableListOf<String>()

        // Permissões de localização básicas
        permissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
        permissions.add(Manifest.permission.ACCESS_COARSE_LOCATION)

        // Permissão de notificação para Android 13+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        return permissions.toTypedArray()
    }

    /**
     * Permissão de background - deve ser solicitada separadamente
     */
    fun getBackgroundLocationPermission(): String? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Manifest.permission.ACCESS_BACKGROUND_LOCATION
        } else null
    }

    /**
     * Verifica se uma permissão específica está concedida
     */
    fun hasPermission(context: Context, permission: String): Boolean {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Verifica se as permissões básicas de localização estão concedidas
     */
    fun hasBasicLocationPermissions(context: Context): Boolean {
        return hasPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ||
                hasPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
    }

    /**
     * Verifica se a permissão de background está concedida (quando necessária)
     */
    fun hasBackgroundLocationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            hasPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        } else {
            true // Não necessário em versões anteriores
        }
    }

    /**
     * Verifica se a permissão de notificação está concedida (Android 13+)
     */
    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            hasPermission(context, Manifest.permission.POST_NOTIFICATIONS)
        } else {
            true // Não necessário em versões anteriores
        }
    }

    /**
     * Verifica se todas as permissões necessárias estão concedidas
     */
    fun hasAllRequiredPermissions(context: Context): Boolean {
        return hasBasicLocationPermissions(context) &&
                hasBackgroundLocationPermission(context) &&
                hasNotificationPermission(context)
    }

    /**
     * Lista permissões que ainda precisam ser solicitadas
     */
    fun getMissingEssentialPermissions(context: Context): List<String> {
        return getEssentialPermissions().filter { permission ->
            !hasPermission(context, permission)
        }
    }

    /**
     * Verifica se o usuário negou permanentemente uma permissão
     */
    fun isPermissionPermanentlyDenied(activity: Activity, permission: String): Boolean {
        return !activity.shouldShowRequestPermissionRationale(permission) &&
                !hasPermission(activity, permission)
    }

    /**
     * Gera mensagem explicativa para cada permissão
     */
    fun getPermissionExplanation(permission: String): String {
        return when (permission) {
            Manifest.permission.ACCESS_FINE_LOCATION ->
                "Localização precisa é necessária para rastrear sua posição exata"

            Manifest.permission.ACCESS_COARSE_LOCATION ->
                "Localização aproximada é usada como alternativa para economizar bateria"

            Manifest.permission.ACCESS_BACKGROUND_LOCATION ->
                "Acesso à localização em background permite rastrear mesmo com o app fechado"

            Manifest.permission.POST_NOTIFICATIONS ->
                "Notificações são necessárias para mostrar o status do rastreamento"

            else -> "Esta permissão é necessária para o funcionamento do app"
        }
    }

    /**
     * Verifica se é necessário mostrar explicação antes de solicitar permissão
     */
    fun shouldShowRationale(activity: Activity, permissions: Array<String>): Boolean {
        return permissions.any { permission ->
            activity.shouldShowRequestPermissionRationale(permission)
        }
    }
}