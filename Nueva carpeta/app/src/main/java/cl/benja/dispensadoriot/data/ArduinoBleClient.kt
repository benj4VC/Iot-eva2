
package cl.benja.dispensadoriot.data

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.UUID

@SuppressLint("MissingPermission")
object ArduinoBleClient {

    // -----------------------------------------
    // CONFIGURACION DEL DISPOSITIVO
    // -----------------------------------------

    private const val NOMBRE_DISPOSITIVO = "Dispensador_IoT"

    private const val INTERVALO_REINTENTO = 3000L
    private const val TIEMPO_BUSQUEDA = 12000L

    private val UUID_SERVICIO = UUID.fromString(
        "19B10000-E8F2-537E-4F6C-D104768A1214"
    )

    private val UUID_COMANDO = UUID.fromString(
        "19B10001-E8F2-537E-4F6C-D104768A1214"
    )

    private val UUID_RESPUESTA = UUID.fromString(
        "19B10002-E8F2-537E-4F6C-D104768A1214"
    )

    private val UUID_DESCRIPTOR = UUID.fromString(
        "00002902-0000-1000-8000-00805f9b34fb"
    )

    private val mainHandler = Handler(Looper.getMainLooper())

    // -----------------------------------------
    // ESTADO BLUETOOTH
    // -----------------------------------------

    private var scanner: BluetoothLeScanner? = null
    private var scanCallback: ScanCallback? = null
    private var timeoutScan: Runnable? = null

    private var bluetoothGatt: BluetoothGatt? = null

    private var caracteristicaComando: BluetoothGattCharacteristic? = null
    private var caracteristicaRespuesta: BluetoothGattCharacteristic? = null

    private var contextoAplicacion: Context? = null

    // -----------------------------------------
    // RECONEXION AUTOMATICA
    // -----------------------------------------

    private var reconexionAutomaticaActiva = false

    private var reconexionProgramada: Runnable? = null

    private var onReconnecting: (() -> Unit)? = null

    // -----------------------------------------
    // CALLBACKS
    // -----------------------------------------

    private var onConnected: (() -> Unit)? = null
    private var onDisconnected: (() -> Unit)? = null
    private var onMessageReceived: ((String) -> Unit)? = null
    private var onError: ((String) -> Unit)? = null
    private var onCommandSent: ((Boolean, String) -> Unit)? = null

    // -----------------------------------------
    // BUSCAR ARDUINO MANUALMENTE
    // -----------------------------------------

    fun buscarArduino(
        context: Context,
        onEncontrado: (BluetoothDevice) -> Unit,
        onError: (String) -> Unit
    ) {

        detenerBusqueda()
        cancelarReconexionProgramada()

        iniciarBusquedaInterna(
            context.applicationContext,
            onEncontrado,
            onError
        )
    }

    // -----------------------------------------
    // INICIAR BUSQUEDA BLE
    // -----------------------------------------

    private fun iniciarBusquedaInterna(
        context: Context,
        onEncontrado: (BluetoothDevice) -> Unit,
        onFallo: (String) -> Unit
    ) {

        detenerBusqueda()

        val manager = context.getSystemService(
            BluetoothManager::class.java
        )

        val adapter = manager.adapter

        if (!adapter.isEnabled) {
            onFallo("Bluetooth está desactivado.")
            return
        }

        val bluetoothScanner = adapter.bluetoothLeScanner

        if (bluetoothScanner == null) {
            onFallo("No se puede iniciar la búsqueda BLE.")
            return
        }

        scanner = bluetoothScanner

        var encontrado = false

        lateinit var callback: ScanCallback

        callback = object : ScanCallback() {

            override fun onScanResult(
                callbackType: Int,
                result: ScanResult
            ) {

                if (encontrado) return

                val nombre = result.scanRecord?.deviceName
                    ?: runCatching {
                        result.device.name
                    }.getOrNull()

                if (nombre == NOMBRE_DISPOSITIVO) {

                    encontrado = true

                    detenerBusqueda()

                    mainHandler.post {
                        onEncontrado(result.device)
                    }
                }
            }

            override fun onScanFailed(errorCode: Int) {

                mainHandler.post {

                    if (scanCallback !== callback) return@post

                    detenerBusqueda()

                    onFallo(
                        "Error al buscar dispositivos BLE: $errorCode"
                    )
                }
            }
        }

        scanCallback = callback

        val configuracion = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        try {

            bluetoothScanner.startScan(
                null,
                configuracion,
                callback
            )

            val timeout = Runnable {

                if (!encontrado) {

                    detenerBusqueda()

                    onFallo(
                        "No se encontró la Arduino."
                    )
                }
            }

            timeoutScan = timeout

            mainHandler.postDelayed(
                timeout,
                TIEMPO_BUSQUEDA
            )

        } catch (e: Exception) {

            detenerBusqueda()

            onFallo(
                e.message ?: "No se pudo iniciar la búsqueda BLE."
            )
        }
    }

    // -----------------------------------------
    // DETENER BUSQUEDA
    // -----------------------------------------

    fun detenerBusqueda() {

        timeoutScan?.let {
            mainHandler.removeCallbacks(it)
        }

        timeoutScan = null

        val actual = scanCallback
        val bluetoothScanner = scanner

        if (actual != null && bluetoothScanner != null) {

            runCatching {
                bluetoothScanner.stopScan(actual)
            }
        }

        scanCallback = null
        scanner = null
    }

    // -----------------------------------------
    // CONECTAR CON ARDUINO
    // -----------------------------------------

    fun conectar(
        context: Context,
        device: BluetoothDevice,
        onConnected: () -> Unit,
        onDisconnected: () -> Unit,
        onMessageReceived: (String) -> Unit,
        onError: (String) -> Unit,
        onReconnecting: (() -> Unit)? = null
    ) {

        detenerBusqueda()
        cancelarReconexionProgramada()
        cerrarGattActual()

        contextoAplicacion = context.applicationContext

        this.onConnected = onConnected
        this.onDisconnected = onDisconnected
        this.onMessageReceived = onMessageReceived
        this.onError = onError
        this.onReconnecting = onReconnecting

        // Se activa la reconexion automatica
        // a partir de esta conexion.
        reconexionAutomaticaActiva = true

        conectarInterno(
            contextoAplicacion!!,
            device
        )
    }

    // -----------------------------------------
    // CONECTAR INTERNAMENTE
    // -----------------------------------------

    private fun conectarInterno(
        context: Context,
        device: BluetoothDevice
    ) {

        if (!reconexionAutomaticaActiva) return

        if (bluetoothGatt != null) return

        try {

            val nuevoGatt = device.connectGatt(
                context.applicationContext,
                false,
                gattCallback,
                BluetoothDevice.TRANSPORT_LE
            )

            if (nuevoGatt == null) {

                notificarError(
                    "No se pudo iniciar la conexión BLE."
                )

                programarReconexion()
                return
            }

            bluetoothGatt = nuevoGatt

        } catch (e: Exception) {

            notificarError(
                e.message ?: "Error al conectar con la Arduino."
            )

            programarReconexion()
        }
    }

    // -----------------------------------------
    // PROGRAMAR RECONEXION AUTOMATICA
    // -----------------------------------------

    private fun programarReconexion() {

        if (!reconexionAutomaticaActiva) return

        if (contextoAplicacion == null) return

        if (reconexionProgramada != null) return

        val tarea = Runnable {

            reconexionProgramada = null

            if (!reconexionAutomaticaActiva) return@Runnable

            if (bluetoothGatt != null) return@Runnable

            if (scanCallback != null) return@Runnable

            onReconnecting?.invoke()

            val context = contextoAplicacion ?: return@Runnable

            // Buscar nuevamente la Arduino.
            iniciarBusquedaInterna(
                context,

                onEncontrado = { device ->

                    if (reconexionAutomaticaActiva) {

                        conectarInterno(
                            context,
                            device
                        )
                    }
                },

                onFallo = {

                    // Si no encuentra la Arduino,
                    // programa otro intento.
                    programarReconexion()
                }
            )
        }

        reconexionProgramada = tarea

        mainHandler.postDelayed(
            tarea,
            INTERVALO_REINTENTO
        )
    }

    // -----------------------------------------
    // CANCELAR REINTENTO PROGRAMADO
    // -----------------------------------------

    private fun cancelarReconexionProgramada() {

        reconexionProgramada?.let {
            mainHandler.removeCallbacks(it)
        }

        reconexionProgramada = null
    }

    // -----------------------------------------
    // CERRAR GATT ACTUAL
    // -----------------------------------------

    private fun cerrarGattActual() {

        val actual = bluetoothGatt

        bluetoothGatt = null

        caracteristicaComando = null
        caracteristicaRespuesta = null

        actual?.let {

            runCatching {
                it.disconnect()
            }

            runCatching {
                it.close()
            }
        }
    }

    // -----------------------------------------
    // NOTIFICAR ERROR
    // -----------------------------------------

    private fun notificarError(mensaje: String) {

        mainHandler.post {
            onError?.invoke(mensaje)
        }
    }

    // -----------------------------------------
    // MANEJAR DESCONEXION INESPERADA
    // -----------------------------------------

    private fun manejarDesconexion(gatt: BluetoothGatt) {

        if (bluetoothGatt !== gatt) {

            runCatching {
                gatt.close()
            }

            return
        }

        caracteristicaComando = null
        caracteristicaRespuesta = null

        bluetoothGatt = null

        runCatching {
            gatt.close()
        }

        mainHandler.post {

            onDisconnected?.invoke()

            // Reconectar solamente si no fue
            // una desconexion voluntaria.
            if (reconexionAutomaticaActiva) {

                programarReconexion()
            }
        }
    }

    // -----------------------------------------
    // MANEJAR ERROR DE GATT
    // -----------------------------------------

    private fun manejarFalloGatt(
        gatt: BluetoothGatt,
        mensaje: String
    ) {

        if (bluetoothGatt !== gatt) return

        bluetoothGatt = null

        caracteristicaComando = null
        caracteristicaRespuesta = null

        runCatching {
            gatt.close()
        }

        mainHandler.post {

            onDisconnected?.invoke()
            onError?.invoke(mensaje)

            if (reconexionAutomaticaActiva) {
                programarReconexion()
            }
        }
    }

    // -----------------------------------------
    // EVENTOS DE CONEXION BLE
    // -----------------------------------------

    private val gattCallback = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(
            gatt: BluetoothGatt,
            status: Int,
            newState: Int
        ) {

            if (bluetoothGatt !== gatt) {

                runCatching {
                    gatt.close()
                }

                return
            }

            if (
                status == BluetoothGatt.GATT_SUCCESS &&
                newState == BluetoothProfile.STATE_CONNECTED
            ) {

                val iniciado = gatt.discoverServices()

                if (!iniciado) {

                    manejarFalloGatt(
                        gatt,
                        "No se pudieron buscar los servicios BLE."
                    )
                }

            } else if (
                newState == BluetoothProfile.STATE_DISCONNECTED
            ) {

                manejarDesconexion(gatt)

            } else if (status != BluetoothGatt.GATT_SUCCESS) {

                manejarFalloGatt(
                    gatt,
                    "Error de conexión BLE. Código: $status"
                )
            }
        }

        // -------------------------------------
        // SERVICIOS BLE
        // -------------------------------------

        override fun onServicesDiscovered(
            gatt: BluetoothGatt,
            status: Int
        ) {

            if (bluetoothGatt !== gatt) return

            if (status != BluetoothGatt.GATT_SUCCESS) {

                manejarFalloGatt(
                    gatt,
                    "No se pudieron descubrir los servicios BLE."
                )

                return
            }

            val servicio = gatt.getService(UUID_SERVICIO)

            if (servicio == null) {

                manejarFalloGatt(
                    gatt,
                    "No se encontró el servicio BLE del dispensador."
                )

                return
            }

            val comando = servicio.getCharacteristic(UUID_COMANDO)
            val respuesta = servicio.getCharacteristic(UUID_RESPUESTA)

            if (comando == null || respuesta == null) {

                manejarFalloGatt(
                    gatt,
                    "Faltan características BLE en la Arduino."
                )

                return
            }

            caracteristicaComando = comando
            caracteristicaRespuesta = respuesta

            val notificacionActivada =
                gatt.setCharacteristicNotification(
                    respuesta,
                    true
                )

            if (!notificacionActivada) {

                manejarFalloGatt(
                    gatt,
                    "No se pudieron activar las notificaciones BLE."
                )

                return
            }

            val descriptor = respuesta.getDescriptor(UUID_DESCRIPTOR)

            if (descriptor == null) {

                manejarFalloGatt(
                    gatt,
                    "No se encontró el descriptor de notificaciones."
                )

                return
            }

            val resultado = if (Build.VERSION.SDK_INT >= 33) {

                gatt.writeDescriptor(
                    descriptor,
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                ) == BluetoothStatusCodes.SUCCESS

            } else {

                descriptor.value =
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE

                gatt.writeDescriptor(descriptor)
            }

            if (!resultado) {

                manejarFalloGatt(
                    gatt,
                    "No se pudieron configurar las notificaciones BLE."
                )
            }
        }

        // -------------------------------------
        // NOTIFICACIONES ACTIVADAS
        // -------------------------------------

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {

            if (bluetoothGatt !== gatt) return

            if (descriptor.uuid == UUID_DESCRIPTOR) {

                mainHandler.post {

                    if (status == BluetoothGatt.GATT_SUCCESS) {

                        // Conexion completamente establecida.
                        cancelarReconexionProgramada()

                        onConnected?.invoke()

                    } else {

                        manejarFalloGatt(
                            gatt,
                            "No se pudieron activar las notificaciones."
                        )
                    }
                }
            }
        }

        // -------------------------------------
        // RECIBIR NOTIFICACIONES ANDROID 13+
        // -------------------------------------

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {

            if (bluetoothGatt !== gatt) return

            if (characteristic.uuid == UUID_RESPUESTA) {

                val mensaje = value.toString(Charsets.UTF_8)

                mainHandler.post {
                    onMessageReceived?.invoke(mensaje)
                }
            }
        }

        // -------------------------------------
        // COMPATIBILIDAD ANDROID ANTERIOR
        // -------------------------------------

        @Deprecated("Método anterior de recepción BLE")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {

            if (bluetoothGatt !== gatt) return

            if (
                Build.VERSION.SDK_INT < 33 &&
                characteristic.uuid == UUID_RESPUESTA
            ) {

                val mensaje = characteristic.value
                    ?.toString(Charsets.UTF_8)
                    ?: return

                mainHandler.post {
                    onMessageReceived?.invoke(mensaje)
                }
            }
        }

        // -------------------------------------
        // RESULTADO DE ENVIO DE COMANDO
        // -------------------------------------

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {

            if (bluetoothGatt !== gatt) return

            if (characteristic.uuid == UUID_COMANDO) {

                mainHandler.post {

                    onCommandSent?.invoke(
                        status == BluetoothGatt.GATT_SUCCESS,

                        if (status == BluetoothGatt.GATT_SUCCESS) {
                            "Comando enviado correctamente."
                        } else {
                            "Error al enviar el comando BLE."
                        }
                    )

                    onCommandSent = null
                }
            }
        }
    }

    // -----------------------------------------
    // ENVIAR COMANDO A ARDUINO
    // -----------------------------------------

    fun enviarComando(
        comando: String,
        onResultado: (Boolean, String) -> Unit
    ) {

        val gatt = bluetoothGatt
        val characteristic = caracteristicaComando

        if (gatt == null || characteristic == null) {

            onResultado(
                false,
                "La Arduino no está conectada."
            )

            return
        }

        val datos = comando.toByteArray(Charsets.UTF_8)

        if (datos.size > 20) {

            onResultado(
                false,
                "El comando supera los 20 bytes permitidos."
            )

            return
        }

        onCommandSent = onResultado

        try {

            val iniciado = if (Build.VERSION.SDK_INT >= 33) {

                gatt.writeCharacteristic(
                    characteristic,
                    datos,
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                ) == BluetoothStatusCodes.SUCCESS

            } else {

                characteristic.writeType =
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT

                characteristic.value = datos

                gatt.writeCharacteristic(characteristic)
            }

            if (!iniciado) {

                onCommandSent = null

                onResultado(
                    false,
                    "No se pudo iniciar el envío BLE."
                )
            }

        } catch (e: Exception) {

            onCommandSent = null

            onResultado(
                false,
                e.message ?: "Error al enviar el comando."
            )
        }
    }

    // -----------------------------------------
    // DESCONECTAR VOLUNTARIAMENTE
    // -----------------------------------------

    fun desconectar() {

        // Desactivar primero la reconexion.
        reconexionAutomaticaActiva = false

        cancelarReconexionProgramada()

        detenerBusqueda()

        cerrarGattActual()

        contextoAplicacion = null

        // Liberar callbacks.
        onConnected = null
        onDisconnected = null
        onMessageReceived = null
        onError = null
        onReconnecting = null
        onCommandSent = null
    }
}
