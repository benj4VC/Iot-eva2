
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

@Composable
fun InicioScreen(
    nivelComida: Int,
    mensaje: String,

    // Estados BLE recibidos desde DispensadorApp.
    probandoArduinoState: MutableState<Boolean>,
    conectadoArduinoState: MutableState<Boolean?>,
    estadoArduinoState: MutableState<String>,
    respuestaArduinoState: MutableState<String>,

    // Enviar distancia recibida hacia Firebase.
    onSensorReading: (Float) -> Unit,

    onControl: () -> Unit,
    onLogout: () -> Unit
) {

    var mostrarConfirmacion by remember {
        mutableStateOf(false)
    }

    // Estados BLE compartidos con DispensadorApp.
    var probandoArduino by probandoArduinoState
    var conectadoArduino by conectadoArduinoState
    var estadoArduino by estadoArduinoState
    var respuestaArduino by respuestaArduinoState

    // -------------------------------------------------
    // CALCULO DEL NIVEL MEDIANTE HC-SR04
    // -------------------------------------------------

    val distanciaSensor = Regex(
        "D:([0-9]+(?:\\.[0-9]+)?)cm"
    ).find(respuestaArduino)
        ?.groupValues
        ?.getOrNull(1)
        ?.toFloatOrNull()

    // Calibracion provisional:
    // 30 cm = recipiente vacio.
    // 5 cm = recipiente lleno.
    val nivelSensor = distanciaSensor?.let { distancia ->

        (
                (30f - distancia) * 100f / 25f
                ).toInt().coerceIn(0, 100)
    }

    // Si existe medicion local, mostrarla.
    // Si no, mostrar el nivel recibido de Firebase.
    val nivelMostrar = nivelSensor ?: nivelComida

    // -------------------------------------------------
    // CONTEXTO Y PERMISOS BLUETOOTH
    // -------------------------------------------------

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

    // -------------------------------------------------
    // BUSCAR Y CONECTAR ARDUINO
    // -------------------------------------------------

    val iniciarBusqueda: () -> Unit = {

        val bluetoothManager =
            context.getSystemService(BluetoothManager::class.java)

        val bluetoothAdapter = bluetoothManager.adapter

        if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled) {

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
                                "Arduino conectada correctamente."

                            // Prueba automatica de comunicacion.
                            ArduinoBleClient.enviarComando("PING") {
                                    exito, resultado ->

                                if (!exito) {
                                    respuestaArduino = resultado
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
                        // RECIBIR MENSAJES DEL ARDUINO
                        // ---------------------------------

                        onMessageReceived = { respuesta ->

                            respuestaArduino =
                                "Respuesta Arduino: $respuesta"

                            // Extraer la distancia enviada por Arduino.
                            val distancia = Regex(
                                "D:([0-9]+(?:\\.[0-9]+)?)cm"
                            )
                                .find(respuesta)
                                ?.groupValues
                                ?.getOrNull(1)
                                ?.toFloatOrNull()

                            // Enviar solamente mediciones validas.
                            if (
                                distancia != null &&
                                distancia in 2f..400f
                            ) {

                                onSensorReading(distancia)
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

    // -------------------------------------------------
    // SOLICITAR PERMISOS BLUETOOTH
    // -------------------------------------------------

    val solicitarPermisos = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { resultados ->

        if (resultados.values.all { it }) {

            iniciarBusqueda()

        } else {

            probandoArduino = false
            conectadoArduino = false

            estadoArduino = "Permisos denegados"

            respuestaArduino =
                "Debes conceder los permisos Bluetooth para continuar."
        }
    }

    // -------------------------------------------------
    // INTERFAZ PRINCIPAL
    // -------------------------------------------------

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

                Text(
                    text = "Estado actual",
                    color = Color.Gray
                )

                Text(
                    text = "Listo para dispensar",
                    fontSize = 18.sp
                )

                Text(
                    text = "Nivel de alimento estimado",
                    color = Color.Gray
                )

                // Porcentaje calculado con el sensor o Firebase.
                Text(
                    text = "$nivelMostrar %",
                    fontSize = 32.sp,
                    color = Azul
                )

                // Barra de progreso.
                LinearProgressIndicator(
                    progress = {
                        nivelMostrar / 100f
                    },

                    modifier = Modifier.fillMaxWidth(),

                    color = Turquesa
                )

                // Mostrar distancia detectada localmente.
                if (distanciaSensor != null) {

                    Text(
                        text = "Distancia detectada: " +
                                String.format(
                                    java.util.Locale.getDefault(),
                                    "%.1f cm",
                                    distanciaSensor
                                ),

                        fontSize = 14.sp,
                        color = Color.DarkGray
                    )

                    Text(
                        text = "Medición recibida desde HC-SR04",

                        fontSize = 12.sp,
                        color = Turquesa
                    )

                } else if (conectadoArduino == true) {

                    Text(
                        text = "Esperando medición del sensor...",

                        fontSize = 13.sp,
                        color = Color.Gray
                    )
                }

                Text(
                    text = "Calibración provisional: 30 cm = vacío y 5 cm = lleno.",

                    fontSize = 11.sp,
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
                        color = Color.DarkGray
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
            text = "El nivel mostrado mediante el sensor es una estimación provisional.",

            fontSize = 12.sp,
            color = Color.Gray
        )
    }

    // -------------------------------------------------
    // CONFIRMACION ANTES DE CERRAR SESION
    // -------------------------------------------------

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
