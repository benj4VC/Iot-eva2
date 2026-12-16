
package cl.benja.dispensadoriot.ui.screens

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.os.Build

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

import cl.benja.dispensadoriot.data.ArduinoBleClient

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

import cl.benja.dispensadoriot.Azul
import cl.benja.dispensadoriot.Fondo
import cl.benja.dispensadoriot.Turquesa

@Suppress("UNUSED_PARAMETER")
@Composable
fun InicioScreen(
    nivelComida: Int,
    mensaje: String,

    // Estados BLE recibidos desde DispensadorApp.
    probandoArduinoState: MutableState<Boolean>,
    conectadoArduinoState: MutableState<Boolean?>,
    estadoArduinoState: MutableState<String>,
    respuestaArduinoState: MutableState<String>,

    // Se conserva temporalmente para mantener
    // la compatibilidad con DispensadorApp.
    onSensorReading: (Float) -> Unit,

    onControl: () -> Unit,
    onLogout: () -> Unit
) {

    var mostrarConfirmacion by remember {
        mutableStateOf(false)
    }

    // =================================================
    // ESTADOS BLE COMPARTIDOS
    // =================================================

    var probandoArduino by probandoArduinoState
    var conectadoArduino by conectadoArduinoState
    var estadoArduino by estadoArduinoState
    var respuestaArduino by respuestaArduinoState

    // =================================================
    // SENSOR DE PROXIMIDAD HC-SR04
    // =================================================

    val distanciaSensor = remember(respuestaArduino) {

        Regex(
            "D:([0-9]+(?:\\.[0-9]+)?)cm"
        )
            .find(respuestaArduino)
            ?.groupValues
            ?.getOrNull(1)
            ?.toFloatOrNull()
            ?.takeIf { it in 2f..254f }
    }

    val objetoDetectado = distanciaSensor?.let {
        it <= 15f
    }

    val estadoProximidad = when {

        conectadoArduino != true ->
            "Sin conexión con el sensor"

        respuestaArduino == "SIN_LECTURA" ->
            "No se obtuvo una lectura válida"

        objetoDetectado == true ->
            "Objeto detectado. Activación automática."

        objetoDetectado == false ->
            "Sin objeto cercano"

        else ->
            "Esperando medición del sensor..."
    }

    val colorProximidad = when {

        conectadoArduino != true ->
            Color.Gray

        respuestaArduino == "SIN_LECTURA" ->
            MaterialTheme.colorScheme.error

        objetoDetectado == true ->
            Turquesa

        else ->
            Azul
    }

    // =================================================
    // CONTEXTO Y PERMISOS BLUETOOTH
    // =================================================

    val context = LocalContext.current

    val permisosBluetooth = remember {

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {

            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            )

        } else {

            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        }
    }

    // =================================================
    // BUSCAR Y CONECTAR ARDUINO
    // =================================================

    val iniciarBusqueda: () -> Unit = {

        val bluetoothManager =
            context.getSystemService(BluetoothManager::class.java)

        val bluetoothAdapter = bluetoothManager?.adapter

        if (
            bluetoothAdapter == null ||
            !bluetoothAdapter.isEnabled
        ) {

            probandoArduino = false
            conectadoArduino = false

            estadoArduino = "Bluetooth desactivado"

            respuestaArduino =
                "Activa el Bluetooth del celular."

        } else {

            probandoArduino = true
            conectadoArduino = null

            estadoArduino = "Buscando Arduino..."
            respuestaArduino = ""

            ArduinoBleClient.buscarArduino(
                context = context,

                onEncontrado = { dispositivoEncontrado ->

                    estadoArduino =
                        "Arduino encontrada. Conectando..."

                    ArduinoBleClient.conectar(
                        context = context,
                        device = dispositivoEncontrado,

                        // ---------------------------------
                        // CONEXION EXITOSA
                        // ---------------------------------

                        onConnected = {

                            probandoArduino = false
                            conectadoArduino = true

                            estadoArduino = "Conectado por BLE"

                            respuestaArduino =
                                "Verificando comunicación con Arduino..."

                            // Verificar comunicación mediante
                            // una trama binaria PING.
                            ArduinoBleClient.enviarComando("PING") {
                                    exito, resultado ->

                                respuestaArduino = if (exito) {
                                    "Comunicación verificada correctamente (ACK)."
                                } else {
                                    resultado
                                }
                            }
                        },

                        // ---------------------------------
                        // DESCONEXION INESPERADA
                        // ---------------------------------

                        onDisconnected = {

                            probandoArduino = true
                            conectadoArduino = false

                            estadoArduino =
                                "Conexión perdida. Esperando reconexión..."

                            respuestaArduino =
                                "Se perdió la conexión. Intentando recuperar Bluetooth..."
                        },

                        // ---------------------------------
                        // RECIBIR INFORMACION DEL ARDUINO
                        // ---------------------------------

                        onMessageReceived = { respuesta ->

                            when {

                                respuesta.startsWith("D:") -> {

                                    // Distancia de proximidad.
                                    respuestaArduino = respuesta
                                }

                                respuesta == "SIN_LECTURA" -> {

                                    respuestaArduino = respuesta
                                }

                                respuesta.startsWith("TRAMA_INVALIDA") -> {

                                    respuestaArduino = respuesta

                                    estadoArduino =
                                        "Se recibió una trama inválida"
                                }

                                respuesta.startsWith("EVENTO_HORARIO:") -> {

                                    respuestaArduino = respuesta

                                    estadoArduino =
                                        "Dispensación programada ejecutada"
                                }

                                else -> {

                                    respuestaArduino = respuesta
                                }
                            }
                        },

                        // ---------------------------------
                        // ERRORES
                        // ---------------------------------

                        onError = { error ->

                            probandoArduino = false
                            conectadoArduino = false

                            estadoArduino = "Error de conexión"
                            respuestaArduino = error
                        },

                        // ---------------------------------
                        // RECONEXION AUTOMATICA
                        // ---------------------------------

                        onReconnecting = {

                            probandoArduino = true
                            conectadoArduino = false

                            estadoArduino = "Reconectando..."

                            respuestaArduino =
                                "Buscando nuevamente el dispensador..."
                        }
                    )
                },

                // -----------------------------------------
                // ERROR AL BUSCAR ARDUINO
                // -----------------------------------------

                onError = { error ->

                    probandoArduino = false
                    conectadoArduino = false

                    estadoArduino =
                        "No se pudo encontrar Arduino"

                    respuestaArduino = error
                }
            )
        }
    }

    // =================================================
    // SOLICITAR PERMISOS BLUETOOTH
    // =================================================

    val solicitarPermisos = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { resultados ->

        if (
            resultados.values.all { it } &&
            resultados.isNotEmpty()
        ) {

            iniciarBusqueda()

        } else {

            probandoArduino = false
            conectadoArduino = false

            estadoArduino = "Permisos denegados"

            respuestaArduino =
                "Debes conceder los permisos Bluetooth para continuar."
        }
    }

    // =================================================
    // INTERFAZ PRINCIPAL
    // =================================================

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Fondo)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),

        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {

        // ---------------------------------------------
        // ENCABEZADO
        // ---------------------------------------------

        Row(
            modifier = Modifier.fillMaxWidth(),

            verticalAlignment = Alignment.CenterVertically,

            horizontalArrangement = Arrangement.SpaceBetween
        ) {

            Text(
                text = "¡Hola!",
                fontSize = 28.sp,
                color = Azul
            )

            TextButton(
                onClick = {
                    mostrarConfirmacion = true
                }
            ) {

                Text(
                    text = "Cerrar sesión",
                    color = Azul
                )
            }
        }

        Text(
            text = "Estado de tu dispensador",
            fontSize = 16.sp,
            color = Color.DarkGray
        )

        // ---------------------------------------------
        // INFORMACION DEL DISPENSADOR
        // ---------------------------------------------

        Card(
            colors = CardDefaults.cardColors(
                containerColor = Color.White
            ),

            shape = RoundedCornerShape(20.dp)
        ) {

            Column(
                modifier = Modifier.padding(20.dp),

                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {

                Text(
                    text = "🐾  Dispensador principal",
                    fontSize = 20.sp,
                    color = Azul
                )

                Text(
                    text = when (conectadoArduino) {

                        true -> "● Conectado por BLE"

                        false -> "● Sin conexión BLE"

                        null -> "● Sin comprobar"
                    },

                    color = if (conectadoArduino == true) {
                        Turquesa
                    } else {
                        Color.Gray
                    }
                )

                HorizontalDivider()

                // Estado del dispensador.
                Text(
                    text = "Estado actual",
                    color = Color.Gray
                )

                Text(
                    text = if (conectadoArduino == true) {
                        "Listo para dispensar"
                    } else {
                        "Esperando conexión"
                    },

                    fontSize = 18.sp,
                    color = Azul
                )

                HorizontalDivider()

                // -------------------------------------
                // SENSOR DE PROXIMIDAD
                // -------------------------------------

                Text(
                    text = "Sensor de proximidad HC-SR04",
                    color = Azul,
                    fontSize = 17.sp
                )

                Text(
                    text = estadoProximidad,
                    fontSize = 16.sp,
                    color = colorProximidad
                )

                if (distanciaSensor != null) {

                    Text(
                        text = "Distancia detectada: " +
                                String.format(
                                    java.util.Locale.getDefault(),
                                    "%.1f",
                                    distanciaSensor
                                ) + " cm",

                        fontSize = 14.sp,
                        color = Color.DarkGray
                    )

                } else if (conectadoArduino == true) {

                    Text(
                        text = "Esperando medición del sensor...",

                        fontSize = 13.sp,
                        color = Color.Gray
                    )
                }

                Text(
                    text = "La detección a 15 cm o menos activa automáticamente la compuerta. El sensor no mide la cantidad de alimento.",

                    fontSize = 12.sp,
                    color = Color.Gray
                )

                Text(
                    text = "El sensor vuelve a quedar preparado cuando el objeto se aleja a más de 20 cm.",

                    fontSize = 12.sp,
                    color = Color.Gray
                )
            }
        }

        // ---------------------------------------------
        // CONEXION CON ARDUINO
        // ---------------------------------------------

        Card(
            colors = CardDefaults.cardColors(
                containerColor = Color.White
            ),

            shape = RoundedCornerShape(20.dp)
        ) {

            Column(
                modifier = Modifier.padding(16.dp),

                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {

                Text(
                    text = "Conexión con Arduino",
                    fontSize = 20.sp,
                    color = Azul
                )

                Text(
                    text = "Bluetooth Low Energy (BLE)",
                    color = Color.Gray
                )

                Button(
                    onClick = {

                        val permisosPendientes =
                            permisosBluetooth.filter {

                                ContextCompat.checkSelfPermission(
                                    context,
                                    it
                                ) != PackageManager.PERMISSION_GRANTED
                            }

                        if (permisosPendientes.isNotEmpty()) {

                            solicitarPermisos.launch(
                                permisosPendientes.toTypedArray()
                            )

                        } else {

                            iniciarBusqueda()
                        }
                    },

                    enabled = !probandoArduino && conectadoArduino != true,

                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),

                    colors = ButtonDefaults.buttonColors(
                        containerColor = Azul
                    )
                ) {

                    if (probandoArduino) {

                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )

                    } else {

                        Text(
                            if (conectadoArduino == true) {
                                "Arduino conectada"
                            } else {
                                "Buscar y conectar por BLE"
                            }
                        )
                    }
                }

                Text(
                    text = "Estado: $estadoArduino",

                    color = when {

                        conectadoArduino == true -> Turquesa

                        probandoArduino -> Azul

                        else -> MaterialTheme.colorScheme.error
                    }
                )

                if (respuestaArduino.isNotEmpty()) {

                    Text(
                        text = respuestaArduino,
                        color = Color.DarkGray,
                        fontSize = 13.sp
                    )
                }

                // -------------------------------------
                // DESCONECTAR MANUALMENTE
                // -------------------------------------

                if (conectadoArduino == true) {

                    OutlinedButton(
                        onClick = {

                            ArduinoBleClient.desconectar()

                            conectadoArduino = false
                            probandoArduino = false

                            estadoArduino = "Desconectado"

                            respuestaArduino =
                                "Arduino desconectada manualmente."
                        },

                        modifier = Modifier.fillMaxWidth()
                    ) {

                        Text("Desconectar Arduino")
                    }
                }
            }
        }

        // ---------------------------------------------
        // ULTIMA ACTIVIDAD
        // ---------------------------------------------

        Card(
            colors = CardDefaults.cardColors(
                containerColor = Color.White
            )
        ) {

            Column(
                modifier = Modifier.padding(16.dp)
            ) {

                Text(
                    text = "Última actividad",
                    color = Color.Gray
                )

                Spacer(Modifier.height(6.dp))

                Text(text = mensaje)
            }
        }

        // ---------------------------------------------
        // BOTON CONTROL
        // ---------------------------------------------

        Button(
            onClick = onControl,

            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),

            colors = ButtonDefaults.buttonColors(
                containerColor = Azul
            )
        ) {

            Text("Controlar dispensador")
        }

        Text(
            text = "El dispensador puede activarse por proximidad, desde la aplicación o mediante horarios programados.",

            fontSize = 12.sp,
            color = Color.Gray
        )
    }

    // =================================================
    // CONFIRMACION ANTES DE CERRAR SESION
    // =================================================

    if (mostrarConfirmacion) {

        AlertDialog(
            onDismissRequest = {
                mostrarConfirmacion = false
            },

            title = {
                Text("Cerrar sesión")
            },

            text = {
                Text("¿Estás seguro de que deseas cerrar la sesión?")
            },

            confirmButton = {

                TextButton(
                    onClick = {

                        mostrarConfirmacion = false
                        onLogout()
                    }
                ) {

                    Text("Cerrar sesión")
                }
            },

            dismissButton = {

                TextButton(
                    onClick = {
                        mostrarConfirmacion = false
                    }
                ) {

                    Text("Cancelar")
                }
            }
        )
    }
}
