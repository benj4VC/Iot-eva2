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
import java.text.Normalizer
import java.util.ArrayDeque
import java.util.Calendar
import java.util.UUID

@SuppressLint("MissingPermission")
object ArduinoBleClient {

    // =====================================================
    // CONFIGURACION
    // =====================================================

    private const val NOMBRE_DISPOSITIVO = "Dispensador_IoT"

    private const val INTERVALO_REINTENTO = 3000L
    private const val TIEMPO_BUSQUEDA = 12000L
    private const val MAX_INTENTOS_RECONEXION = 5
    private const val TIEMPO_ESPERA_ACK = 2500L

    private const val CABECERA = 0xA5

    // Comandos principales
    const val CMD_PING = 0x01
    const val CMD_ABRIR_COMPUERTA = 0x10
    const val CMD_CERRAR_COMPUERTA = 0x11
    const val CMD_DISTANCIA = 0x20

    // Sincronizacion del reloj
    private const val CMD_HORA_ANO = 0x30
    private const val CMD_HORA_MES = 0x31
    private const val CMD_HORA_DIA = 0x32
    private const val CMD_HORA_HORA = 0x33
    private const val CMD_HORA_MINUTO = 0x34
    private const val CMD_HORA_SEGUNDO = 0x35
    private const val CMD_HORA_DIA_SEMANA = 0x36
    private const val CMD_HORA_CONFIRMAR = 0x37

    // Configuracion de horarios
    private const val CMD_HORARIO_SELECCIONAR = 0x40
    private const val CMD_HORARIO_HORA = 0x41
    private const val CMD_HORARIO_MINUTO = 0x42
    private const val CMD_HORARIO_DIAS = 0x43
    private const val CMD_HORARIO_ACTIVO = 0x44
    private const val CMD_HORARIO_GUARDAR = 0x45
    private const val CMD_HORARIO_ELIMINAR = 0x46

    // Respuestas
    private const val CMD_ACK = 0x80
    private const val CMD_NACK = 0x81
    private const val CMD_EVENTO_HORARIO = 0x82

    // UUID BLE: se conservan los del firmware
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

    // =====================================================
    // ESTADO BLE
    // =====================================================

    private var scanner: BluetoothLeScanner? = null
    private var scanCallback: ScanCallback? = null
    private var timeoutScan: Runnable? = null

    private var bluetoothGatt: BluetoothGatt? = null

    private var caracteristicaComando: BluetoothGattCharacteristic? = null
    private var caracteristicaRespuesta: BluetoothGattCharacteristic? = null

    private var contextoAplicacion: Context? = null

    // =====================================================
    // RECONEXION AUTOMATICA
    // =====================================================

    private var reconexionAutomaticaActiva = false
    private var reconexionProgramada: Runnable? = null
    private var intentosReconexion = 0

    private var onReconnecting: (() -> Unit)? = null

    // =====================================================
    // CALLBACKS
    // =====================================================

    private var onConnected: (() -> Unit)? = null
    private var onDisconnected: (() -> Unit)? = null
    private var onMessageReceived: ((String) -> Unit)? = null
    private var onError: ((String) -> Unit)? = null

    // =====================================================
    // COLA DE COMANDOS Y CONFIRMACIONES ACK
    // =====================================================

    private data class ComandoPendiente(
        val comando: Int,
        val valor: Int,
        val grupoId: Long
    )

    private val colaComandos = ArrayDeque<ComandoPendiente>()

    private var comandoActivo: ComandoPendiente? = null
    private var timeoutComando: Runnable? = null

    private var siguienteGrupoId = 1L

    private val callbacksGrupo =
        mutableMapOf<Long, (Boolean, String) -> Unit>()

    private val restantesGrupo =
        mutableMapOf<Long, Int>()

    // =====================================================
    // EJECUTAR EN HILO PRINCIPAL
    // =====================================================

    private fun enHiloPrincipal(accion: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            accion()
        } else {
            mainHandler.post(accion)
        }
    }

    // =====================================================
    // BUSCAR ARDUINO
    // =====================================================

    fun buscarArduino(
        context: Context,
        onEncontrado: (BluetoothDevice) -> Unit,
        onError: (String) -> Unit
    ) {
        detenerBusqueda()
        cancelarReconexionProgramada()

        reconexionAutomaticaActiva = false
        intentosReconexion = 0

        iniciarBusquedaInterna(
            context.applicationContext,
            onEncontrado,
            onError
        )
    }

    private fun iniciarBusquedaInterna(
        context: Context,
        onEncontrado: (BluetoothDevice) -> Unit,
        onFallo: (String) -> Unit
    ) {
        detenerBusqueda()

        val manager =
            context.getSystemService(BluetoothManager::class.java)

        val adapter = manager?.adapter

        if (adapter == null || !adapter.isEnabled) {
            onFallo("Bluetooth está desactivado o no está disponible.")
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
                        "No se encontró el dispensador durante la búsqueda de 12 segundos."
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

    // =====================================================
    // DETENER BUSQUEDA
    // =====================================================

    fun detenerBusqueda() {

        timeoutScan?.let {
            mainHandler.removeCallbacks(it)
        }

        timeoutScan = null

        val callbackActual = scanCallback
        val scannerActual = scanner

        if (callbackActual != null && scannerActual != null) {
            runCatching {
                scannerActual.stopScan(callbackActual)
            }
        }

        scanCallback = null
        scanner = null
    }

    // =====================================================
    // CONECTAR CON ARDUINO
    // =====================================================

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

        cerrarGattActual("Nueva conexión BLE iniciada.")

        contextoAplicacion = context.applicationContext

        this.onConnected = onConnected
        this.onDisconnected = onDisconnected
        this.onMessageReceived = onMessageReceived
        this.onError = onError
        this.onReconnecting = onReconnecting

        reconexionAutomaticaActiva = true
        intentosReconexion = 0

        conectarInterno(
            contextoAplicacion!!,
            device
        )
    }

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
                e.message ?: "Error al conectar con el Arduino."
            )

            programarReconexion()
        }
    }

    // =====================================================
    // RECONEXION AUTOMATICA
    // =====================================================

    private fun programarReconexion() {

        if (!reconexionAutomaticaActiva) return
        if (contextoAplicacion == null) return
        if (reconexionProgramada != null) return

        if (intentosReconexion >= MAX_INTENTOS_RECONEXION) {
            reconexionAutomaticaActiva = false

            notificarError(
                "Se alcanzó el máximo de $MAX_INTENTOS_RECONEXION intentos. Pulsa Buscar y conectar por BLE para intentarlo nuevamente."
            )

            return
        }

        val tarea = Runnable {

            reconexionProgramada = null

            if (!reconexionAutomaticaActiva) return@Runnable
            if (bluetoothGatt != null) return@Runnable
            if (scanCallback != null) return@Runnable

            intentosReconexion++

            onReconnecting?.invoke()

            val context = contextoAplicacion ?: return@Runnable

            iniciarBusquedaInterna(
                context,

                onEncontrado = { device ->

                    if (reconexionAutomaticaActiva) {
                        conectarInterno(context, device)
                    }
                },

                onFallo = {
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

    private fun cancelarReconexionProgramada() {
        reconexionProgramada?.let {
            mainHandler.removeCallbacks(it)
        }

        reconexionProgramada = null
    }

    // =====================================================
    // CERRAR GATT
    // =====================================================

    private fun cerrarGattActual(
        motivo: String? = null
    ) {
        fallarTodosLosComandos(
            motivo ?: "La conexión BLE se cerró."
        )

        val actual = bluetoothGatt

        bluetoothGatt = null
        caracteristicaComando = null
        caracteristicaRespuesta = null

        actual?.let {
            runCatching { it.disconnect() }
            runCatching { it.close() }
        }
    }

    private fun notificarError(mensaje: String) {
        mainHandler.post {
            onError?.invoke(mensaje)
        }
    }

    // =====================================================
    // MANEJAR DESCONEXION
    // =====================================================

    private fun manejarDesconexion(gatt: BluetoothGatt) {

        if (bluetoothGatt !== gatt) {
            runCatching {
                gatt.close()
            }
            return
        }

        fallarTodosLosComandos(
            "Se perdió la conexión BLE antes de recibir confirmación."
        )

        caracteristicaComando = null
        caracteristicaRespuesta = null

        bluetoothGatt = null

        runCatching {
            gatt.close()
        }

        mainHandler.post {

            onDisconnected?.invoke()

            if (reconexionAutomaticaActiva) {
                programarReconexion()
            }
        }
    }

    private fun manejarFalloGatt(
        gatt: BluetoothGatt,
        mensaje: String
    ) {
        if (bluetoothGatt !== gatt) return

        fallarTodosLosComandos(mensaje)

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

    // =====================================================
    // CALLBACKS GATT
    // =====================================================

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
                if (!gatt.discoverServices()) {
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
                    "Faltan características BLE en el Arduino."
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
                    "No se encontró el descriptor BLE."
                )
                return
            }

            val resultado = if (Build.VERSION.SDK_INT >= 33) {

                gatt.writeDescriptor(
                    descriptor,
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                ) == BluetoothStatusCodes.SUCCESS

            } else {

                @Suppress("DEPRECATION")
                run {
                    descriptor.value =
                        BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE

                    gatt.writeDescriptor(descriptor)
                }
            }

            if (!resultado) {
                manejarFalloGatt(
                    gatt,
                    "No se pudieron configurar las notificaciones BLE."
                )
            }
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {
            if (bluetoothGatt !== gatt) return
            if (descriptor.uuid != UUID_DESCRIPTOR) return

            mainHandler.post {

                if (status == BluetoothGatt.GATT_SUCCESS) {

                    cancelarReconexionProgramada()
                    intentosReconexion = 0

                    onConnected?.invoke()

                } else {
                    manejarFalloGatt(
                        gatt,
                        "No se pudieron activar las notificaciones BLE."
                    )
                }
            }
        }

        // Android 13 o superior
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            if (bluetoothGatt !== gatt) return
            if (characteristic.uuid != UUID_RESPUESTA) return

            mainHandler.post {
                procesarTramaRecibida(value)
            }
        }

        // Android 7 hasta Android 12
        @Deprecated("Método anterior de recepción BLE")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (bluetoothGatt !== gatt) return
            if (characteristic.uuid != UUID_RESPUESTA) return

            if (Build.VERSION.SDK_INT < 33) {
                val value = characteristic.value?.copyOf() ?: return

                mainHandler.post {
                    procesarTramaRecibida(value)
                }
            }
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (bluetoothGatt !== gatt) return
            if (characteristic.uuid != UUID_COMANDO) return

            if (status != BluetoothGatt.GATT_SUCCESS) {
                mainHandler.post {
                    val grupo = comandoActivo?.grupoId
                        ?: return@post

                    completarGrupoConError(
                        grupo,
                        "Falló la escritura BLE. Código: $status"
                    )
                }
            }
        }
    }

    // =====================================================
    // VALIDAR TRAMAS RECIBIDAS
    // =====================================================

    private fun procesarTramaRecibida(
        trama: ByteArray
    ) {
        if (trama.size != 4) {
            onMessageReceived?.invoke(
                "TRAMA_INVALIDA: longitud ${trama.size}"
            )
            return
        }

        val cabecera = trama[0].toInt() and 0xFF
        val comando = trama[1].toInt() and 0xFF
        val valor = trama[2].toInt() and 0xFF
        val firma = trama[3].toInt() and 0xFF

        if (cabecera != CABECERA) {
            onMessageReceived?.invoke(
                "TRAMA_INVALIDA: cabecera incorrecta"
            )
            return
        }

        if (firma != (comando xor valor)) {
            onMessageReceived?.invoke(
                "TRAMA_INVALIDA: XOR incorrecto"
            )
            return
        }

        when (comando) {

            CMD_ACK -> {
                procesarACK(valor)
            }

            CMD_NACK -> {
                val activo = comandoActivo
                val detalle = descripcionNack(valor)

                if (activo != null) {
                    completarGrupoConError(
                        activo.grupoId,
                        "Arduino rechazó la trama: $detalle"
                    )
                } else {
                    onMessageReceived?.invoke(
                        "NACK: $detalle"
                    )
                }
            }

            CMD_DISTANCIA -> {
                if (valor == 0xFF) {
                    onMessageReceived?.invoke("SIN_LECTURA")
                } else {
                    onMessageReceived?.invoke("D:${valor}cm")
                }
            }

            CMD_EVENTO_HORARIO -> {
                onMessageReceived?.invoke(
                    "EVENTO_HORARIO:$valor"
                )
            }

            else -> {
                onMessageReceived?.invoke(
                    "TRAMA:$comando:$valor"
                )
            }
        }
    }

    // =====================================================
    // PROCESAR ACK
    // =====================================================

    private fun procesarACK(
        comandoConfirmado: Int
    ) {
        val activo = comandoActivo

        if (activo == null) {
            onMessageReceived?.invoke(
                "ACK recibido sin comando pendiente."
            )
            return
        }

        if (activo.comando != comandoConfirmado) {
            onMessageReceived?.invoke(
                "ACK no coincidente. Esperado: ${activo.comando}, recibido: $comandoConfirmado"
            )
            return
        }

        timeoutComando?.let {
            mainHandler.removeCallbacks(it)
        }

        timeoutComando = null
        comandoActivo = null

        val restantes =
            (restantesGrupo[activo.grupoId] ?: 1) - 1

        restantesGrupo[activo.grupoId] = restantes

        if (restantes <= 0) {
            val callback = callbacksGrupo.remove(activo.grupoId)

            restantesGrupo.remove(activo.grupoId)

            callback?.invoke(
                true,
                "Arduino confirmó la operación (ACK)."
            )
        }

        procesarSiguienteComando()
    }

    private fun descripcionNack(
        codigo: Int
    ): String {
        return when (codigo) {
            0x01 -> "longitud incorrecta"
            0x02 -> "cabecera inválida"
            0x03 -> "verificación XOR incorrecta"
            0x04 -> "comando desconocido"
            0x05 -> "valor fuera de rango"
            0x06 -> "secuencia de configuración incorrecta"
            0x07 -> "fecha u hora inválida"
            else -> "error $codigo"
        }
    }

    // =====================================================
    // CREAR TRAMAS
    // =====================================================

    private fun crearTrama(
        comando: Int,
        valor: Int
    ): ByteArray {
        return byteArrayOf(
            CABECERA.toByte(),
            comando.toByte(),
            valor.toByte(),
            (comando xor valor).toByte()
        )
    }

    fun construirTramaParaPrueba(
        comando: Int,
        valor: Int
    ): ByteArray? {
        if (comando !in 0..255 || valor !in 0..255) {
            return null
        }

        return crearTrama(comando, valor)
    }

    // =====================================================
    // ENVIAR COMANDO BINARIO
    // =====================================================

    fun enviarComando(
        comando: Int,
        valor: Int = 0,
        onResultado: (Boolean, String) -> Unit
    ) {
        if (comando !in 0..255 || valor !in 0..255) {
            onResultado(
                false,
                "El comando o valor debe estar entre 0 y 255."
            )
            return
        }

        encolarSecuencia(
            listOf(comando to valor),
            onResultado
        )
    }

    // Compatibilidad temporal con llamadas anteriores.
    // PING se convierte internamente en una trama binaria.
    fun enviarComando(
        comando: String,
        onResultado: (Boolean, String) -> Unit
    ) {
        val par = when (comando.trim().uppercase()) {

            "PING" -> CMD_PING to 0

            "ABRIR", "OPEN" ->
                CMD_ABRIR_COMPUERTA to 0

            "CERRAR", "CLOSE" ->
                CMD_CERRAR_COMPUERTA to 0

            else -> {
                onResultado(
                    false,
                    "Comando de texto no reconocido."
                )
                return
            }
        }

        enviarComando(
            par.first,
            par.second,
            onResultado
        )
    }

    // =====================================================
    // ABRIR Y CERRAR COMPUERTA
    // =====================================================

    fun abrirCompuerta(
        onResultado: (Boolean, String) -> Unit
    ) {
        enviarComando(
            CMD_ABRIR_COMPUERTA,
            0,
            onResultado
        )
    }

    fun cerrarCompuerta(
        onResultado: (Boolean, String) -> Unit
    ) {
        enviarComando(
            CMD_CERRAR_COMPUERTA,
            0,
            onResultado
        )
    }

    // =====================================================
    // COLA DE COMANDOS
    // Solo se envía una trama a la vez.
    // Se espera su ACK antes de enviar la siguiente.
    // =====================================================

    private fun encolarSecuencia(
        tramas: List<Pair<Int, Int>>,
        onResultado: (Boolean, String) -> Unit
    ) {
        enHiloPrincipal {

            if (tramas.isEmpty()) {
                onResultado(
                    true,
                    "No hay datos pendientes para enviar."
                )
                return@enHiloPrincipal
            }

            if (
                bluetoothGatt == null ||
                caracteristicaComando == null
            ) {
                onResultado(
                    false,
                    "El Arduino no está conectado por BLE."
                )
                return@enHiloPrincipal
            }

            val grupoId = siguienteGrupoId++

            callbacksGrupo[grupoId] = onResultado
            restantesGrupo[grupoId] = tramas.size

            tramas.forEach { (comando, valor) ->
                colaComandos.addLast(
                    ComandoPendiente(
                        comando,
                        valor,
                        grupoId
                    )
                )
            }

            procesarSiguienteComando()
        }
    }

    private fun procesarSiguienteComando() {

        if (comandoActivo != null) return
        if (colaComandos.isEmpty()) return

        val gatt = bluetoothGatt
        val characteristic = caracteristicaComando

        if (gatt == null || characteristic == null) {
            val grupo = colaComandos.peekFirst()?.grupoId
                ?: return

            completarGrupoConError(
                grupo,
                "La conexión BLE ya no está disponible."
            )
            return
        }

        val pendiente = colaComandos.removeFirst()

        comandoActivo = pendiente

        val datos = crearTrama(
            pendiente.comando,
            pendiente.valor
        )

        try {

            val iniciado = if (Build.VERSION.SDK_INT >= 33) {

                gatt.writeCharacteristic(
                    characteristic,
                    datos,
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                ) == BluetoothStatusCodes.SUCCESS

            } else {

                @Suppress("DEPRECATION")
                run {
                    characteristic.writeType =
                        BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT

                    characteristic.value = datos

                    gatt.writeCharacteristic(characteristic)
                }
            }

            if (!iniciado) {
                completarGrupoConError(
                    pendiente.grupoId,
                    "No se pudo iniciar la escritura BLE."
                )
                return
            }

            val timeout = Runnable {

                if (
                    comandoActivo?.grupoId ==
                    pendiente.grupoId
                ) {
                    completarGrupoConError(
                        pendiente.grupoId,
                        "No se recibió ACK del Arduino en el tiempo establecido."
                    )
                }
            }

            timeoutComando = timeout

            mainHandler.postDelayed(
                timeout,
                TIEMPO_ESPERA_ACK
            )

        } catch (e: Exception) {

            completarGrupoConError(
                pendiente.grupoId,
                e.message ?: "Error al enviar la trama BLE."
            )
        }
    }

    private fun completarGrupoConError(
        grupoId: Long,
        mensaje: String
    ) {
        timeoutComando?.let {
            mainHandler.removeCallbacks(it)
        }

        timeoutComando = null

        if (comandoActivo?.grupoId == grupoId) {
            comandoActivo = null
        }

        val pendientes = colaComandos.filter {
            it.grupoId != grupoId
        }

        colaComandos.clear()
        colaComandos.addAll(pendientes)

        restantesGrupo.remove(grupoId)

        val callback = callbacksGrupo.remove(grupoId)

        callback?.invoke(
            false,
            mensaje
        )

        procesarSiguienteComando()
    }

    private fun fallarTodosLosComandos(
        mensaje: String
    ) {
        timeoutComando?.let {
            mainHandler.removeCallbacks(it)
        }

        timeoutComando = null
        comandoActivo = null
        colaComandos.clear()

        val callbacks = callbacksGrupo.values.toList()

        callbacksGrupo.clear()
        restantesGrupo.clear()

        callbacks.forEach {
            it(false, mensaje)
        }
    }

    // =====================================================
    // SINCRONIZAR RELOJ RTC
    // =====================================================

    fun sincronizarReloj(
        onResultado: (Boolean, String) -> Unit
    ) {
        val ahora = Calendar.getInstance()

        val anio = ahora.get(Calendar.YEAR) - 2000
        val mes = ahora.get(Calendar.MONTH) + 1
        val dia = ahora.get(Calendar.DAY_OF_MONTH)
        val hora = ahora.get(Calendar.HOUR_OF_DAY)
        val minuto = ahora.get(Calendar.MINUTE)
        val segundo = ahora.get(Calendar.SECOND)

        val diaSemana = when (
            ahora.get(Calendar.DAY_OF_WEEK)
        ) {
            Calendar.MONDAY -> 1
            Calendar.TUESDAY -> 2
            Calendar.WEDNESDAY -> 3
            Calendar.THURSDAY -> 4
            Calendar.FRIDAY -> 5
            Calendar.SATURDAY -> 6
            else -> 7
        }

        if (anio !in 0..99) {
            onResultado(
                false,
                "El RTC admite años entre 2000 y 2099."
            )
            return
        }

        val tramas = listOf(
            CMD_HORA_ANO to anio,
            CMD_HORA_MES to mes,
            CMD_HORA_DIA to dia,
            CMD_HORA_HORA to hora,
            CMD_HORA_MINUTO to minuto,
            CMD_HORA_SEGUNDO to segundo,
            CMD_HORA_DIA_SEMANA to diaSemana,
            CMD_HORA_CONFIRMAR to 0
        )

        encolarSecuencia(
            tramas,
            onResultado
        )
    }

    // =====================================================
    // SINCRONIZAR HORARIOS
    // =====================================================

    fun sincronizarHorarios(
        horarios: List<Horario>,
        onResultado: (Boolean, String) -> Unit
    ) {
        if (horarios.size > 8) {
            onResultado(
                false,
                "El Arduino admite un máximo de 8 horarios."
            )
            return
        }

        val ordenados = horarios.sortedBy {
            it.hora
        }

        val tramas = mutableListOf<Pair<Int, Int>>()

        for (slot in 0 until 8) {

            val horario = ordenados.getOrNull(slot)

            if (horario == null) {
                tramas += CMD_HORARIO_ELIMINAR to slot
                continue
            }

            val partes = horario.hora.split(":")

            val hora = partes.getOrNull(0)?.toIntOrNull()
            val minuto = partes.getOrNull(1)?.toIntOrNull()

            if (
                hora == null ||
                minuto == null ||
                hora !in 0..23 ||
                minuto !in 0..59
            ) {
                onResultado(
                    false,
                    "El horario ${horario.hora} no tiene formato HH:mm válido."
                )
                return
            }

            val mascaraDias = calcularMascaraDias(
                horario.dias
            )

            if (horario.activo && mascaraDias == 0) {
                onResultado(
                    false,
                    "El horario ${horario.hora} no tiene días válidos."
                )
                return
            }

            tramas += CMD_HORARIO_SELECCIONAR to slot
            tramas += CMD_HORARIO_HORA to hora
            tramas += CMD_HORARIO_MINUTO to minuto
            tramas += CMD_HORARIO_DIAS to mascaraDias

            tramas += CMD_HORARIO_ACTIVO to
                    if (horario.activo) 1 else 0

            tramas += CMD_HORARIO_GUARDAR to slot
        }

        encolarSecuencia(
            tramas,
            onResultado
        )
    }

    // =====================================================
    // SINCRONIZAR RELOJ Y TODOS LOS HORARIOS
    // =====================================================

    fun sincronizarConfiguracion(
        horarios: List<Horario>,
        onResultado: (Boolean, String) -> Unit
    ) {
        if (horarios.size > 8) {
            onResultado(
                false,
                "El Arduino admite un máximo de 8 horarios."
            )
            return
        }

        val ahora = Calendar.getInstance()

        val anio = ahora.get(Calendar.YEAR) - 2000

        if (anio !in 0..99) {
            onResultado(
                false,
                "El RTC admite años entre 2000 y 2099."
            )
            return
        }

        val diaSemana = when (
            ahora.get(Calendar.DAY_OF_WEEK)
        ) {
            Calendar.MONDAY -> 1
            Calendar.TUESDAY -> 2
            Calendar.WEDNESDAY -> 3
            Calendar.THURSDAY -> 4
            Calendar.FRIDAY -> 5
            Calendar.SATURDAY -> 6
            else -> 7
        }

        val tramas = mutableListOf(
            CMD_HORA_ANO to anio,
            CMD_HORA_MES to (ahora.get(Calendar.MONTH) + 1),
            CMD_HORA_DIA to ahora.get(Calendar.DAY_OF_MONTH),
            CMD_HORA_HORA to ahora.get(Calendar.HOUR_OF_DAY),
            CMD_HORA_MINUTO to ahora.get(Calendar.MINUTE),
            CMD_HORA_SEGUNDO to ahora.get(Calendar.SECOND),
            CMD_HORA_DIA_SEMANA to diaSemana,
            CMD_HORA_CONFIRMAR to 0
        )

        val ordenados = horarios.sortedBy {
            it.hora
        }

        for (slot in 0 until 8) {

            val horario = ordenados.getOrNull(slot)

            if (horario == null) {
                tramas += CMD_HORARIO_ELIMINAR to slot
                continue
            }

            val partes = horario.hora.split(":")

            val hora = partes.getOrNull(0)?.toIntOrNull()
            val minuto = partes.getOrNull(1)?.toIntOrNull()

            if (
                hora == null ||
                minuto == null ||
                hora !in 0..23 ||
                minuto !in 0..59
            ) {
                onResultado(
                    false,
                    "El horario ${horario.hora} no tiene formato HH:mm válido."
                )
                return
            }

            val mascaraDias = calcularMascaraDias(
                horario.dias
            )

            if (horario.activo && mascaraDias == 0) {
                onResultado(
                    false,
                    "El horario ${horario.hora} no tiene días válidos."
                )
                return
            }

            tramas += CMD_HORARIO_SELECCIONAR to slot
            tramas += CMD_HORARIO_HORA to hora
            tramas += CMD_HORARIO_MINUTO to minuto
            tramas += CMD_HORARIO_DIAS to mascaraDias

            tramas += CMD_HORARIO_ACTIVO to
                    if (horario.activo) 1 else 0

            tramas += CMD_HORARIO_GUARDAR to slot
        }

        encolarSecuencia(
            tramas,
            onResultado
        )
    }

    // =====================================================
    // CONVERTIR DIAS A MASCARA DE BITS
    // Lunes=bit 0 ... Domingo=bit 6
    // =====================================================

    private fun calcularMascaraDias(
        dias: List<String>
    ): Int {
        var mascara = 0

        dias.forEach { dia ->

            val normalizado = Normalizer.normalize(
                dia,
                Normalizer.Form.NFD
            )
                .replace(Regex("\\p{Mn}+"), "")
                .trim()
                .lowercase()

            val bit = when (normalizado) {
                "lun", "lunes" -> 0
                "mar", "martes" -> 1
                "mie", "miercoles" -> 2
                "jue", "jueves" -> 3
                "vie", "viernes" -> 4
                "sab", "sabado" -> 5
                "dom", "domingo" -> 6
                else -> -1
            }

            if (bit >= 0) {
                mascara = mascara or (1 shl bit)
            }
        }

        return mascara
    }

    // =====================================================
    // DESCONECTAR VOLUNTARIAMENTE
    // =====================================================

    fun desconectar() {

        reconexionAutomaticaActiva = false
        intentosReconexion = 0

        cancelarReconexionProgramada()
        detenerBusqueda()

        cerrarGattActual(
            "Desconexión voluntaria."
        )

        contextoAplicacion = null

        onConnected = null
        onDisconnected = null
        onMessageReceived = null
        onError = null
        onReconnecting = null
    }
}