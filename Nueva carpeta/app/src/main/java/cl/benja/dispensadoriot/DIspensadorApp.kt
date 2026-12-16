package cl.benja.dispensadoriot

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.util.Base64

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext

import cl.benja.dispensadoriot.data.ArduinoBleClient
import cl.benja.dispensadoriot.data.Horario
import cl.benja.dispensadoriot.data.Operacion

import cl.benja.dispensadoriot.ui.screens.ConfigurarAccesoScreen
import cl.benja.dispensadoriot.ui.screens.VerificarAccesoScreen
import cl.benja.dispensadoriot.ui.screens.ControlScreen
import cl.benja.dispensadoriot.ui.screens.HistorialScreen
import cl.benja.dispensadoriot.ui.screens.InicioScreen
import cl.benja.dispensadoriot.ui.screens.LoginScreen
import cl.benja.dispensadoriot.ui.screens.SeleccionarDispensadorScreen

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener

import org.json.JSONArray
import org.json.JSONObject

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

// =====================================================
// NAVEGACION
// =====================================================

private enum class Pantalla {
    LOGIN,
    VERIFICANDO_PIN,
    CONFIGURAR_PIN,
    VALIDAR_PIN,
    ERROR_PIN,
    SELECCION_DISPENSADOR,
    INICIO,
    CONTROL,
    HISTORIAL
}

// =====================================================
// CONFIGURACION GENERAL
// =====================================================

private const val MAX_OPERACIONES_PENDIENTES = 100

private const val NOMBRE_PREFERENCIAS =
    "dispensador_operaciones_offline"

private const val CLAVE_OPERACIONES =
    "operaciones_pendientes"

private const val ITERACIONES_PIN = 150000

private const val ALGORITMO_PIN =
    "PBKDF2WithHmacSHA1"

// =====================================================
// MODELOS
// =====================================================

private data class OperacionPendiente(
    val id: String,
    val uid: String,
    val dispensadorId: String,
    val accion: String,
    val dispositivo: String,
    val fecha: String
)

private data class ConfiguracionPin(
    val salt: String,
    val hash: String,
    val iteraciones: Int,
    val algoritmo: String
)

// =====================================================
// FUNCIONES DE SEGURIDAD DEL PIN
// =====================================================

private fun generarSaltPin(): ByteArray {
    return ByteArray(16).also {
        SecureRandom().nextBytes(it)
    }
}

private fun calcularHashPin(
    pin: String,
    salt: ByteArray,
    iteraciones: Int
): ByteArray {

    val especificacion = PBEKeySpec(
        pin.toCharArray(),
        salt,
        iteraciones,
        256
    )

    return try {
        SecretKeyFactory
            .getInstance(ALGORITMO_PIN)
            .generateSecret(especificacion)
            .encoded
    } finally {
        especificacion.clearPassword()
    }
}

private fun crearConfiguracionPin(
    pin: String
): ConfiguracionPin {

    val salt = generarSaltPin()

    val hash = calcularHashPin(
        pin,
        salt,
        ITERACIONES_PIN
    )

    return ConfiguracionPin(
        salt = Base64.encodeToString(
            salt,
            Base64.NO_WRAP
        ),
        hash = Base64.encodeToString(
            hash,
            Base64.NO_WRAP
        ),
        iteraciones = ITERACIONES_PIN,
        algoritmo = ALGORITMO_PIN
    )
}

private fun verificarPin(
    pin: String,
    configuracion: ConfiguracionPin
): Boolean {

    return try {

        if (configuracion.algoritmo != ALGORITMO_PIN) {
            return false
        }

        val salt = Base64.decode(
            configuracion.salt,
            Base64.NO_WRAP
        )

        val hashGuardado = Base64.decode(
            configuracion.hash,
            Base64.NO_WRAP
        )

        val hashIngresado = calcularHashPin(
            pin,
            salt,
            configuracion.iteraciones
        )

        MessageDigest.isEqual(
            hashGuardado,
            hashIngresado
        )

    } catch (e: Exception) {
        false
    }
}

// =====================================================
// FECHA ACTUAL
// =====================================================

private fun fechaActual(): String {
    return SimpleDateFormat(
        "dd/MM/yyyy HH:mm",
        Locale.getDefault()
    ).format(Date())
}

// =====================================================
// CONVERTIR HORARIO A MAP
// =====================================================

private fun horarioAMap(
    horario: Horario
): Map<String, Any> {

    return mapOf(
        "id" to horario.id,
        "hora" to horario.hora,
        "dias" to horario.dias,
        "activo" to horario.activo
    )
}

// =====================================================
// CONVERTIR OPERACION A MAP
// =====================================================

private fun operacionAMap(
    operacion: Operacion
): Map<String, Any> {

    return mapOf(
        "accion" to operacion.accion,
        "dispositivo" to operacion.dispositivo,
        "fecha" to operacion.fecha
    )
}

// =====================================================
// CARGAR OPERACIONES PENDIENTES
// =====================================================

private fun cargarOperacionesPendientes(
    preferencias: SharedPreferences
): List<OperacionPendiente> {

    val contenido = preferencias.getString(
        CLAVE_OPERACIONES,
        "[]"
    ) ?: "[]"

    return try {

        val arreglo = JSONArray(contenido)

        val resultado =
            mutableListOf<OperacionPendiente>()

        for (i in 0 until arreglo.length()) {

            val item = arreglo.optJSONObject(i) ?: continue

            val operacion = OperacionPendiente(
                id = item.optString("id"),
                uid = item.optString("uid"),
                dispensadorId = item.optString("dispensadorId"),
                accion = item.optString("accion"),
                dispositivo = item.optString("dispositivo"),
                fecha = item.optString("fecha")
            )

            if (
                operacion.id.isNotBlank() &&
                operacion.uid.isNotBlank() &&
                operacion.dispensadorId.isNotBlank()
            ) {
                resultado.add(operacion)
            }
        }

        resultado

    } catch (e: Exception) {
        emptyList()
    }
}

// =====================================================
// GUARDAR OPERACIONES PENDIENTES
// =====================================================

private fun guardarOperacionesPendientes(
    preferencias: SharedPreferences,
    operaciones: List<OperacionPendiente>
) {

    val arreglo = JSONArray()

    operaciones.forEach { operacion ->

        val item = JSONObject()

        item.put("id", operacion.id)
        item.put("uid", operacion.uid)
        item.put("dispensadorId", operacion.dispensadorId)
        item.put("accion", operacion.accion)
        item.put("dispositivo", operacion.dispositivo)
        item.put("fecha", operacion.fecha)

        arreglo.put(item)
    }

    preferencias.edit()
        .putString(
            CLAVE_OPERACIONES,
            arreglo.toString()
        )
        .apply()
}

// =====================================================
// APLICACION PRINCIPAL
// =====================================================

@Composable
fun DispensadorApp() {

    // =================================================
    // FIREBASE Y CONTEXTO
    // =================================================

    val contextoAplicacion =
        LocalContext.current.applicationContext

    val baseDatos = remember {
        FirebaseDatabase.getInstance(
            "https://dispensadoriot-6f9bf-default-rtdb.firebaseio.com"
        ).reference
    }

    val firebaseAuth = remember {
        FirebaseAuth.getInstance()
    }

    val uid = firebaseAuth.currentUser?.uid

    val preferenciasOffline =
        remember(contextoAplicacion) {
            contextoAplicacion.getSharedPreferences(
                NOMBRE_PREFERENCIAS,
                Context.MODE_PRIVATE
            )
        }

    // =================================================
    // NAVEGACION
    // =================================================

    var pantalla by remember {
        mutableStateOf(
            if (firebaseAuth.currentUser != null) {
                Pantalla.VERIFICANDO_PIN
            } else {
                Pantalla.LOGIN
            }
        )
    }

    var correo by remember {
        mutableStateOf("")
    }

    var contrasena by remember {
        mutableStateOf("")
    }

    // =================================================
    // ESTADOS DEL PIN
    // =================================================

    var configuracionPin by remember {
        mutableStateOf<ConfiguracionPin?>(null)
    }

    var pinProcesando by remember {
        mutableStateOf(false)
    }

    var errorPin by remember {
        mutableStateOf("")
    }

    // =================================================
    // DISPENSADOR SELECCIONADO
    // =================================================

    var dispensadorSeleccionado by remember {
        mutableStateOf<String?>(null)
    }

    var dispositivo by remember {
        mutableStateOf("Celular 1")
    }

    var nivelComida by remember {
        mutableIntStateOf(75)
    }

    // =================================================
    // ESTADOS BLE
    // =================================================

    val probandoArduinoState = remember {
        mutableStateOf(false)
    }

    val conectadoArduinoState = remember {
        mutableStateOf<Boolean?>(null)
    }

    val estadoArduinoState = remember {
        mutableStateOf("Sin comprobar")
    }

    val respuestaArduinoState = remember {
        mutableStateOf("")
    }

    // =================================================
    // ESTADOS GENERALES
    // =================================================

    var mensaje by remember {
        mutableStateOf("Sin operaciones todavía")
    }

    val operaciones = remember {
        mutableStateListOf<Operacion>()
    }

    val horarios = remember {
        mutableStateListOf<Horario>()
    }

    // =================================================
    // ALMACENAMIENTO LOCAL
    // =================================================

    var operacionesPendientes by remember {
        mutableStateOf(
            cargarOperacionesPendientes(
                preferenciasOffline
            )
        )
    }

    val operacionesSincronizando = remember {
        mutableSetOf<String>()
    }

    // =================================================
    // CONSULTAR CONFIGURACION DEL PIN
    // =================================================

    DisposableEffect(uid, pantalla) {

        if (
            pantalla != Pantalla.VERIFICANDO_PIN ||
            uid == null
        ) {
            onDispose { }
        } else {

            pinProcesando = true
            errorPin = ""

            val referenciaPin = baseDatos
                .child("usuarios")
                .child(uid)
                .child("seguridad")
                .child("pin")

            val listenerPin =
                object : ValueEventListener {

                    override fun onDataChange(
                        snapshot: DataSnapshot
                    ) {

                        pinProcesando = false

                        if (!snapshot.exists()) {

                            configuracionPin = null
                            pantalla = Pantalla.CONFIGURAR_PIN

                        } else {

                            val salt = snapshot
                                .child("salt")
                                .getValue(String::class.java)

                            val hash = snapshot
                                .child("hash")
                                .getValue(String::class.java)

                            val iteraciones = snapshot
                                .child("iteraciones")
                                .getValue(Int::class.java)

                            val algoritmo = snapshot
                                .child("algoritmo")
                                .getValue(String::class.java)

                            if (
                                salt.isNullOrBlank() ||
                                hash.isNullOrBlank() ||
                                iteraciones == null ||
                                algoritmo.isNullOrBlank()
                            ) {

                                errorPin =
                                    "La configuración del PIN está incompleta."

                                pantalla = Pantalla.ERROR_PIN

                            } else {

                                configuracionPin =
                                    ConfiguracionPin(
                                        salt = salt,
                                        hash = hash,
                                        iteraciones = iteraciones,
                                        algoritmo = algoritmo
                                    )

                                pantalla = Pantalla.VALIDAR_PIN
                            }
                        }
                    }

                    override fun onCancelled(
                        error: DatabaseError
                    ) {

                        pinProcesando = false

                        errorPin =
                            "No se pudo consultar el PIN: ${error.message}"

                        pantalla = Pantalla.ERROR_PIN
                    }
                }

            referenciaPin.addListenerForSingleValueEvent(
                listenerPin
            )

            onDispose {
                referenciaPin.removeEventListener(listenerPin)
            }
        }
    }

    // =================================================
    // GUARDAR PIN
    // =================================================

    fun guardarPinUsuario(pin: String) {

        val uidActual = uid

        if (uidActual == null) {
            errorPin = "No existe una sesión activa."
            return
        }

        if (
            pin.length != 6 ||
            !pin.all { it.isDigit() }
        ) {
            errorPin = "El PIN debe contener seis dígitos."
            return
        }

        pinProcesando = true
        errorPin = ""

        Thread {

            val resultado = try {
                crearConfiguracionPin(pin)
            } catch (e: Exception) {
                null
            }

            Handler(Looper.getMainLooper()).post {

                if (resultado == null) {

                    pinProcesando = false
                    errorPin =
                        "No se pudo generar la protección del PIN."

                } else {

                    val datosPin = mapOf(
                        "salt" to resultado.salt,
                        "hash" to resultado.hash,
                        "iteraciones" to resultado.iteraciones,
                        "algoritmo" to resultado.algoritmo
                    )

                    baseDatos
                        .child("usuarios")
                        .child(uidActual)
                        .child("seguridad")
                        .child("pin")
                        .setValue(datosPin)
                        .addOnSuccessListener {

                            configuracionPin = resultado
                            pinProcesando = false
                            errorPin = ""

                            respuestaArduinoState.value =
                                "PIN configurado correctamente."

                            pantalla =
                                Pantalla.SELECCION_DISPENSADOR
                        }
                        .addOnFailureListener { error ->

                            pinProcesando = false

                            errorPin =
                                "No se pudo guardar el PIN: ${error.message}"
                        }
                }
            }

        }.start()
    }

    // =================================================
    // VALIDAR PIN
    // =================================================

    fun comprobarPinUsuario(pin: String) {

        val configuracion = configuracionPin

        if (configuracion == null) {
            errorPin = "No se encontró la configuración del PIN."
            return
        }

        if (
            pin.length != 6 ||
            !pin.all { it.isDigit() }
        ) {
            errorPin = "Ingresa los seis dígitos."
            return
        }

        pinProcesando = true
        errorPin = ""

        Thread {

            val correcto = verificarPin(
                pin,
                configuracion
            )

            Handler(Looper.getMainLooper()).post {

                pinProcesando = false

                if (correcto) {

                    errorPin = ""

                    pantalla =
                        Pantalla.SELECCION_DISPENSADOR

                } else {

                    errorPin =
                        "PIN incorrecto. Inténtalo nuevamente."
                }
            }

        }.start()
    }

    // =================================================
    // SINCRONIZAR OPERACIONES PENDIENTES
    // =================================================

    fun sincronizarOperacionesPendientes() {

        val uidActual = uid ?: return

        val colaActual = cargarOperacionesPendientes(
            preferenciasOffline
        )

        operacionesPendientes = colaActual

        val pendientesUsuario = colaActual.filter {
            it.uid == uidActual
        }

        pendientesUsuario.forEach { pendiente ->

            if (!operacionesSincronizando.add(pendiente.id)) {
                return@forEach
            }

            val operacion = Operacion(
                accion = pendiente.accion,
                dispositivo = pendiente.dispositivo,
                fecha = pendiente.fecha
            )

            baseDatos
                .child("dispensadores")
                .child(pendiente.dispensadorId)
                .child("operaciones")
                .child(pendiente.id)
                .setValue(
                    operacionAMap(operacion)
                )
                .addOnSuccessListener {

                    operacionesSincronizando.remove(
                        pendiente.id
                    )

                    val actualizadas =
                        cargarOperacionesPendientes(
                            preferenciasOffline
                        ).filterNot {
                            it.id == pendiente.id
                        }

                    guardarOperacionesPendientes(
                        preferenciasOffline,
                        actualizadas
                    )

                    operacionesPendientes = actualizadas

                    if (
                        actualizadas.none {
                            it.uid == uidActual
                        }
                    ) {
                        respuestaArduinoState.value =
                            "Operaciones pendientes sincronizadas con Firebase."
                    }
                }
                .addOnFailureListener { error ->

                    operacionesSincronizando.remove(
                        pendiente.id
                    )

                    respuestaArduinoState.value =
                        "Operación conservada localmente. " +
                                "Pendiente de sincronización: ${error.message}"
                }
        }
    }

    val sincronizarPendientesActualizado =
        rememberUpdatedState(
            newValue = {
                sincronizarOperacionesPendientes()
            }
        )

    // =================================================
    // REGISTRAR OPERACION
    // =================================================

    fun registrarOperacion(accion: String) {

        val idDispensador =
            dispensadorSeleccionado ?: return

        val uidActual = uid ?: return

        val pendientesActuales =
            cargarOperacionesPendientes(
                preferenciasOffline
            )

        operacionesPendientes = pendientesActuales

        val cantidadUsuario =
            pendientesActuales.count {
                it.uid == uidActual
            }

        if (
            cantidadUsuario >= MAX_OPERACIONES_PENDIENTES
        ) {

            respuestaArduinoState.value =
                "La cola local está llena. Sincroniza las operaciones pendientes."

            return
        }

        val operacion = Operacion(
            accion = accion,
            dispositivo = dispositivo,
            fecha = fechaActual()
        )

        val referenciaOperaciones = baseDatos
            .child("dispensadores")
            .child(idDispensador)
            .child("operaciones")

        val idOperacion =
            referenciaOperaciones.push().key
                ?: UUID.randomUUID().toString()

        val pendiente = OperacionPendiente(
            id = idOperacion,
            uid = uidActual,
            dispensadorId = idDispensador,
            accion = operacion.accion,
            dispositivo = operacion.dispositivo,
            fecha = operacion.fecha
        )

        val colaActualizada =
            pendientesActuales + pendiente

        guardarOperacionesPendientes(
            preferenciasOffline,
            colaActualizada
        )

        operacionesPendientes = colaActualizada

        operaciones.add(
            0,
            operacion
        )

        mensaje =
            "${operacion.accion} · ${operacion.fecha}"

        respuestaArduinoState.value =
            "Operación guardada localmente. Sincronizando..."

        sincronizarOperacionesPendientes()
    }

    // =================================================
    // DETECTAR CONEXION FIREBASE
    // =================================================

    DisposableEffect(uid) {

        if (uid == null) {

            onDispose { }

        } else {

            val referenciaConexion = baseDatos
                .child(".info")
                .child("connected")

            val listenerConexion =
                object : ValueEventListener {

                    override fun onDataChange(
                        snapshot: DataSnapshot
                    ) {

                        val conectado =
                            snapshot.getValue(Boolean::class.java)
                                ?: false

                        if (conectado) {
                            sincronizarPendientesActualizado.value()
                        }
                    }

                    override fun onCancelled(
                        error: DatabaseError
                    ) {

                        respuestaArduinoState.value =
                            "No se pudo comprobar la conexión con Firebase."
                    }
                }

            referenciaConexion.addValueEventListener(
                listenerConexion
            )

            onDispose {
                referenciaConexion.removeEventListener(
                    listenerConexion
                )
            }
        }
    }

    // =================================================
    // SINCRONIZAR HORARIOS CON ARDUINO
    // =================================================

    fun sincronizarHorariosArduino(
        listaHorarios: List<Horario>,
        registrarEnHistorial: Boolean = false
    ) {

        if (conectadoArduinoState.value != true) {

            respuestaArduinoState.value =
                "Horarios guardados en Firebase. " +
                        "Conecta Arduino para sincronizarlos."

            return
        }

        if (listaHorarios.size > 8) {

            respuestaArduinoState.value =
                "Error: Arduino admite máximo 8 horarios."

            return
        }

        respuestaArduinoState.value =
            "Sincronizando reloj y horarios con Arduino..."

        ArduinoBleClient.sincronizarConfiguracion(
            horarios = listaHorarios
        ) { exito, resultado ->

            respuestaArduinoState.value = resultado

            if (exito) {

                mensaje =
                    "Horarios sincronizados correctamente con Arduino."

                if (registrarEnHistorial) {
                    registrarOperacion(
                        "Horarios sincronizados con Arduino"
                    )
                }

            } else {

                mensaje =
                    "Error al sincronizar horarios: $resultado"
            }
        }
    }

    // =================================================
    // ESCUCHAR DATOS DE FIREBASE
    // =================================================

    DisposableEffect(
        uid,
        pantalla,
        dispensadorSeleccionado
    ) {

        val idDispensador = dispensadorSeleccionado

        if (
            uid == null ||
            pantalla == Pantalla.LOGIN ||
            pantalla == Pantalla.VERIFICANDO_PIN ||
            pantalla == Pantalla.CONFIGURAR_PIN ||
            pantalla == Pantalla.VALIDAR_PIN ||
            pantalla == Pantalla.ERROR_PIN ||
            pantalla == Pantalla.SELECCION_DISPENSADOR ||
            idDispensador == null
        ) {

            horarios.clear()
            operaciones.clear()

            mensaje = "Sin operaciones todavía"
            nivelComida = 75

            onDispose { }

        } else {

            val referenciaDispensador = baseDatos
                .child("dispensadores")
                .child(idDispensador)

            val referenciaHorarios =
                referenciaDispensador.child("horarios")

            val referenciaOperaciones =
                referenciaDispensador.child("operaciones")

            val referenciaNivel =
                referenciaDispensador.child("nivel")

            // -----------------------------------------
            // LISTENER DE HORARIOS
            // -----------------------------------------

            val listenerHorarios =
                object : ValueEventListener {

                    override fun onDataChange(
                        snapshot: DataSnapshot
                    ) {

                        horarios.clear()

                        snapshot.children.forEach { item ->

                            val id = item.child("id")
                                .getValue(Long::class.java)
                                ?: item.key?.toLongOrNull()

                            val hora = item.child("hora")
                                .getValue(String::class.java)

                            val activo = item.child("activo")
                                .getValue(Boolean::class.java)
                                ?: true

                            val dias = item.child("dias")
                                .children
                                .mapNotNull {
                                    it.getValue(String::class.java)
                                }

                            if (id != null && hora != null) {

                                horarios.add(
                                    Horario(
                                        id = id,
                                        hora = hora,
                                        dias = dias,
                                        activo = activo
                                    )
                                )
                            }
                        }

                        horarios.sortBy {
                            it.hora
                        }
                    }

                    override fun onCancelled(
                        error: DatabaseError
                    ) {

                        mensaje =
                            "Error al cargar horarios: ${error.message}"
                    }
                }

            // -----------------------------------------
            // LISTENER DE OPERACIONES
            // -----------------------------------------

            val listenerOperaciones =
                object : ValueEventListener {

                    override fun onDataChange(
                        snapshot: DataSnapshot
                    ) {

                        operaciones.clear()

                        snapshot.children
                            .toList()
                            .asReversed()
                            .forEach { item ->

                                val accion = item.child("accion")
                                    .getValue(String::class.java)

                                val nombreDispositivo =
                                    item.child("dispositivo")
                                        .getValue(String::class.java)

                                val fecha = item.child("fecha")
                                    .getValue(String::class.java)

                                if (
                                    accion != null &&
                                    nombreDispositivo != null &&
                                    fecha != null
                                ) {

                                    operaciones.add(
                                        Operacion(
                                            accion = accion,
                                            dispositivo = nombreDispositivo,
                                            fecha = fecha
                                        )
                                    )
                                }
                            }

                        val pendientesActuales =
                            cargarOperacionesPendientes(
                                preferenciasOffline
                            )

                        operacionesPendientes = pendientesActuales

                        pendientesActuales
                            .filter {
                                it.uid == uid &&
                                        it.dispensadorId == idDispensador
                            }
                            .forEach { pendiente ->

                                val yaExiste = operaciones.any {

                                    it.accion == pendiente.accion &&
                                            it.dispositivo == pendiente.dispositivo &&
                                            it.fecha == pendiente.fecha
                                }

                                if (!yaExiste) {

                                    operaciones.add(
                                        0,
                                        Operacion(
                                            accion = pendiente.accion,
                                            dispositivo = pendiente.dispositivo,
                                            fecha = pendiente.fecha
                                        )
                                    )
                                }
                            }

                        mensaje = if (operaciones.isNotEmpty()) {

                            "${operaciones.first().accion} · " +
                                    operaciones.first().fecha

                        } else {

                            "Sin operaciones todavía"
                        }
                    }

                    override fun onCancelled(
                        error: DatabaseError
                    ) {

                        mensaje =
                            "Error al cargar historial: ${error.message}"
                    }
                }

            // -----------------------------------------
            // LISTENER DE NIVEL
            // -----------------------------------------

            val listenerNivel =
                object : ValueEventListener {

                    override fun onDataChange(
                        snapshot: DataSnapshot
                    ) {

                        nivelComida =
                            snapshot.getValue(Int::class.java) ?: 75
                    }

                    override fun onCancelled(
                        error: DatabaseError
                    ) {

                        mensaje =
                            "Error al cargar nivel: ${error.message}"
                    }
                }

            referenciaHorarios.addValueEventListener(
                listenerHorarios
            )

            referenciaOperaciones.addValueEventListener(
                listenerOperaciones
            )

            referenciaNivel.addValueEventListener(
                listenerNivel
            )

            onDispose {

                referenciaHorarios.removeEventListener(
                    listenerHorarios
                )

                referenciaOperaciones.removeEventListener(
                    listenerOperaciones
                )

                referenciaNivel.removeEventListener(
                    listenerNivel
                )
            }
        }
    }

    // =================================================
    // INTERFAZ PRINCIPAL
    // =================================================

    Scaffold(
        containerColor = Fondo,

        bottomBar = {

            val mostrarNavegacion =
                pantalla == Pantalla.SELECCION_DISPENSADOR ||
                        pantalla == Pantalla.INICIO ||
                        pantalla == Pantalla.CONTROL ||
                        pantalla == Pantalla.HISTORIAL

            if (mostrarNavegacion) {

                NavigationBar(
                    containerColor = Color.White
                ) {

                    NavigationBarItem(
                        selected =
                            pantalla == Pantalla.SELECCION_DISPENSADOR,

                        onClick = {
                            pantalla =
                                Pantalla.SELECCION_DISPENSADOR
                        },

                        icon = {
                            Text("▦", fontSize = 22.sp)
                        },

                        label = {
                            Text("Dispensadores")
                        }
                    )

                    NavigationBarItem(
                        selected = pantalla == Pantalla.INICIO,

                        onClick = {
                            if (dispensadorSeleccionado != null) {
                                pantalla = Pantalla.INICIO
                            }
                        },

                        icon = {
                            Text("⌂", fontSize = 22.sp)
                        },

                        label = {
                            Text("Inicio")
                        }
                    )

                    NavigationBarItem(
                        selected = pantalla == Pantalla.CONTROL,

                        onClick = {
                            if (dispensadorSeleccionado != null) {
                                pantalla = Pantalla.CONTROL
                            }
                        },

                        icon = {
                            Text("◉", fontSize = 22.sp)
                        },

                        label = {
                            Text("Control")
                        }
                    )

                    NavigationBarItem(
                        selected = pantalla == Pantalla.HISTORIAL,

                        onClick = {
                            if (dispensadorSeleccionado != null) {
                                pantalla = Pantalla.HISTORIAL
                            }
                        },

                        icon = {
                            Text("▤", fontSize = 22.sp)
                        },

                        label = {
                            Text("Historial")
                        }
                    )
                }
            }
        }

    ) { padding ->

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {

            when (pantalla) {

                // =====================================
                // LOGIN
                // =====================================

                Pantalla.LOGIN -> LoginScreen(

                    correo = correo,

                    onCorreoChange = {
                        correo = it
                    },

                    contrasena = contrasena,

                    onContrasenaChange = {
                        contrasena = it
                    },

                    onLogin = {

                        configuracionPin = null
                        pinProcesando = false
                        errorPin = ""

                        pantalla =
                            Pantalla.VERIFICANDO_PIN
                    }
                )

                // =====================================
                // CONSULTAR PIN
                // =====================================

                Pantalla.VERIFICANDO_PIN -> Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    verticalArrangement =
                        androidx.compose.foundation.layout.Arrangement.Center
                ) {

                    CircularProgressIndicator()

                    Spacer(
                        modifier = Modifier.height(16.dp)
                    )

                    Text("Comprobando seguridad de la cuenta...")
                }

                // =====================================
                // CONFIGURAR PIN
                // =====================================

                Pantalla.CONFIGURAR_PIN -> ConfigurarAccesoScreen(

                    onGuardarPin = { pin ->
                        guardarPinUsuario(pin)
                    },

                    guardando = pinProcesando,

                    error = errorPin
                )

                // =====================================
                // VALIDAR PIN
                // =====================================

                Pantalla.VALIDAR_PIN -> VerificarAccesoScreen(

                    onVerificarPin = { pin ->
                        comprobarPinUsuario(pin)
                    },

                    verificando = pinProcesando,

                    error = errorPin
                )

                // =====================================
                // ERROR DE SEGURIDAD
                // =====================================

                Pantalla.ERROR_PIN -> Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    verticalArrangement =
                        androidx.compose.foundation.layout.Arrangement.Center
                ) {

                    Text(
                        text = "No se pudo verificar el acceso",
                        fontSize = 22.sp
                    )

                    Spacer(
                        modifier = Modifier.height(12.dp)
                    )

                    Text(errorPin)

                    Spacer(
                        modifier = Modifier.height(20.dp)
                    )

                    Button(
                        onClick = {
                            pantalla =
                                Pantalla.VERIFICANDO_PIN
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Reintentar")
                    }

                    Button(
                        onClick = {
                            firebaseAuth.signOut()

                            configuracionPin = null
                            errorPin = ""
                            pinProcesando = false

                            pantalla = Pantalla.LOGIN
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Cerrar sesión")
                    }
                }

                // =====================================
                // SELECCIONAR DISPENSADOR
                // =====================================

                Pantalla.SELECCION_DISPENSADOR ->

                    SeleccionarDispensadorScreen(

                        onSeleccionar = { id ->

                            dispensadorSeleccionado = id

                            mensaje =
                                "Cargando dispensador..."

                            pantalla = Pantalla.INICIO
                        }
                    )

                // =====================================
                // INICIO
                // =====================================

                Pantalla.INICIO -> InicioScreen(

                    nivelComida = nivelComida,

                    mensaje = mensaje,

                    probandoArduinoState =
                        probandoArduinoState,

                    conectadoArduinoState =
                        conectadoArduinoState,

                    estadoArduinoState =
                        estadoArduinoState,

                    respuestaArduinoState =
                        respuestaArduinoState,

                    onSensorReading = { _ ->
                    },

                    onControl = {
                        pantalla = Pantalla.CONTROL
                    },

                    onLogout = {

                        ArduinoBleClient.desconectar()

                        probandoArduinoState.value = false
                        conectadoArduinoState.value = null

                        estadoArduinoState.value =
                            "Sin comprobar"

                        respuestaArduinoState.value = ""

                        firebaseAuth.signOut()

                        correo = ""
                        contrasena = ""

                        configuracionPin = null
                        pinProcesando = false
                        errorPin = ""

                        dispensadorSeleccionado = null

                        horarios.clear()
                        operaciones.clear()

                        nivelComida = 75

                        mensaje =
                            "Sin operaciones todavía"

                        pantalla = Pantalla.LOGIN
                    }
                )

                // =====================================
                // CONTROL
                // =====================================

                Pantalla.CONTROL -> ControlScreen(

                    dispositivo = dispositivo,

                    onCambiarDispositivo = {

                        dispositivo =
                            if (dispositivo == "Celular 1") {
                                "Celular 2"
                            } else {
                                "Celular 1"
                            }
                    },

                    nivelComida = nivelComida,

                    horarios = horarios,

                    mensaje = mensaje,

                    respuestaArduino =
                        respuestaArduinoState.value,

                    arduinoConectado =
                        conectadoArduinoState.value == true,

                    // ---------------------------------
                    // DISPENSACION MANUAL
                    // ---------------------------------

                    onDispensar = {

                        val cantidadPendiente =
                            cargarOperacionesPendientes(
                                preferenciasOffline
                            ).count {
                                it.uid == uid
                            }

                        if (
                            cantidadPendiente >=
                            MAX_OPERACIONES_PENDIENTES
                        ) {

                            respuestaArduinoState.value =
                                "No se puede dispensar: " +
                                        "la cola local está llena."

                        } else if (
                            conectadoArduinoState.value != true
                        ) {

                            respuestaArduinoState.value =
                                "No se puede dispensar: Arduino no está conectado."

                        } else {

                            respuestaArduinoState.value =
                                "Enviando orden de apertura..."

                            ArduinoBleClient.abrirCompuerta {
                                    exito, resultado ->

                                respuestaArduinoState.value =
                                    resultado

                                if (exito) {

                                    registrarOperacion(
                                        "Orden manual de dispensación confirmada por Arduino"
                                    )

                                } else {

                                    mensaje =
                                        "No se pudo dispensar: $resultado"
                                }
                            }
                        }
                    },

                    // ---------------------------------
                    // CERRAR COMPUERTA
                    // ---------------------------------

                    onCerrarCompuerta = {

                        if (conectadoArduinoState.value != true) {

                            respuestaArduinoState.value =
                                "No se puede cerrar: Arduino no está conectado."

                        } else {

                            respuestaArduinoState.value =
                                "Enviando orden de cierre..."

                            ArduinoBleClient.cerrarCompuerta {
                                    exito, resultado ->

                                respuestaArduinoState.value =
                                    resultado

                                if (exito) {

                                    registrarOperacion(
                                        "Orden de cierre confirmada por Arduino"
                                    )

                                } else {

                                    mensaje =
                                        "No se pudo cerrar la compuerta: $resultado"
                                }
                            }
                        }
                    },

                    // ---------------------------------
                    // SINCRONIZAR HORARIOS
                    // ---------------------------------

                    onSincronizarHorarios = {

                        sincronizarHorariosArduino(
                            listaHorarios = horarios.toList(),
                            registrarEnHistorial = true
                        )
                    },

                    // ---------------------------------
                    // GUARDAR O EDITAR HORARIO
                    // ---------------------------------

                    onGuardarHorario = { id, hora, dias ->

                        val idDispensador =
                            dispensadorSeleccionado

                        if (
                            uid == null ||
                            idDispensador == null
                        ) {

                            respuestaArduinoState.value =
                                "No hay un usuario o dispensador seleccionado."

                        } else if (
                            id == null && horarios.size >= 8
                        ) {

                            respuestaArduinoState.value =
                                "El Arduino admite máximo 8 horarios."

                        } else {

                            val horarioExistente =
                                horarios.firstOrNull {
                                    it.id == id
                                }

                            val horarioNuevo = Horario(

                                id = id
                                    ?: System.currentTimeMillis(),

                                hora = hora,

                                dias = dias,

                                activo =
                                    horarioExistente?.activo ?: true
                            )

                            baseDatos
                                .child("dispensadores")
                                .child(idDispensador)
                                .child("horarios")
                                .child(horarioNuevo.id.toString())
                                .setValue(
                                    horarioAMap(horarioNuevo)
                                )
                                .addOnSuccessListener {

                                    registrarOperacion(
                                        if (id == null) {
                                            "Horario guardado: $hora"
                                        } else {
                                            "Horario editado: $hora"
                                        }
                                    )

                                    val listaActualizada =
                                        horarios
                                            .filterNot {
                                                it.id == horarioNuevo.id
                                            } +
                                                horarioNuevo

                                    sincronizarHorariosArduino(
                                        listaHorarios =
                                            listaActualizada.sortedBy {
                                                it.hora
                                            }
                                    )
                                }
                                .addOnFailureListener { error ->

                                    mensaje =
                                        "Error al guardar horario: ${error.message}"
                                }
                        }
                    },

                    // ---------------------------------
                    // ACTIVAR / DESACTIVAR HORARIO
                    // ---------------------------------

                    onAlternarHorario = { id ->

                        val idDispensador =
                            dispensadorSeleccionado

                        val horario =
                            horarios.firstOrNull {
                                it.id == id
                            }

                        if (
                            horario != null &&
                            uid != null &&
                            idDispensador != null
                        ) {

                            val actualizado = horario.copy(
                                activo = !horario.activo
                            )

                            baseDatos
                                .child("dispensadores")
                                .child(idDispensador)
                                .child("horarios")
                                .child(id.toString())
                                .setValue(
                                    horarioAMap(actualizado)
                                )
                                .addOnSuccessListener {

                                    registrarOperacion(
                                        if (actualizado.activo) {
                                            "Horario activado: ${horario.hora}"
                                        } else {
                                            "Horario desactivado: ${horario.hora}"
                                        }
                                    )

                                    val listaActualizada =
                                        horarios.map {
                                            if (it.id == id) {
                                                actualizado
                                            } else {
                                                it
                                            }
                                        }

                                    sincronizarHorariosArduino(
                                        listaHorarios =
                                            listaActualizada
                                    )
                                }
                                .addOnFailureListener { error ->

                                    mensaje =
                                        "Error al cambiar horario: ${error.message}"
                                }
                        }
                    },

                    // ---------------------------------
                    // ELIMINAR HORARIO
                    // ---------------------------------

                    onEliminarHorario = { id ->

                        val idDispensador =
                            dispensadorSeleccionado

                        val horario =
                            horarios.firstOrNull {
                                it.id == id
                            }

                        if (
                            horario != null &&
                            uid != null &&
                            idDispensador != null
                        ) {

                            baseDatos
                                .child("dispensadores")
                                .child(idDispensador)
                                .child("horarios")
                                .child(id.toString())
                                .removeValue()
                                .addOnSuccessListener {

                                    registrarOperacion(
                                        "Horario eliminado: ${horario.hora}"
                                    )

                                    val listaActualizada =
                                        horarios.filterNot {
                                            it.id == id
                                        }

                                    sincronizarHorariosArduino(
                                        listaHorarios =
                                            listaActualizada
                                    )
                                }
                                .addOnFailureListener { error ->

                                    mensaje =
                                        "Error al eliminar horario: ${error.message}"
                                }
                        }
                    }
                )

                // =====================================
                // HISTORIAL
                // =====================================

                Pantalla.HISTORIAL -> HistorialScreen(
                    operaciones = operaciones
                )
            }
        }
    }
}