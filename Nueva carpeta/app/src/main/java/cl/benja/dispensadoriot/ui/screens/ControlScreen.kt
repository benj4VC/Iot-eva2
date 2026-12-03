
package cl.benja.dispensadoriot.ui.screens

import android.app.TimePickerDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cl.benja.dispensadoriot.Azul
import cl.benja.dispensadoriot.Turquesa
import cl.benja.dispensadoriot.data.Horario
import java.util.Locale
import kotlin.math.roundToInt

// Calibracion provisional del sensor.
private const val DISTANCIA_VACIO_CM = 30f
private const val DISTANCIA_LLENO_CM = 5f

// Obtener la distancia enviada por Arduino mediante BLE.
private fun extraerDistanciaCm(mensaje: String): Float? {

    val coincidencia = Regex(
        "D:([0-9]+(?:\\.[0-9]+)?)cm"
    ).find(mensaje)

    return coincidencia
        ?.groupValues
        ?.getOrNull(1)
        ?.toFloatOrNull()
}

// Convertir la distancia en un porcentaje aproximado.
private fun calcularNivelEstimado(distanciaCm: Float): Int {

    val porcentaje =
        (DISTANCIA_VACIO_CM - distanciaCm) * 100f /
                (DISTANCIA_VACIO_CM - DISTANCIA_LLENO_CM)

    return porcentaje.roundToInt().coerceIn(0, 100)
}

@Composable
fun ControlScreen(
    dispositivo: String,
    onCambiarDispositivo: () -> Unit,
    nivelComida: Int,
    horarios: SnapshotStateList<Horario>,
    mensaje: String,
    respuestaArduino: String,
    arduinoConectado: Boolean,
    onDispensar: () -> Unit,
    onGuardarHorario: (Long?, String, List<String>) -> Unit,
    onAlternarHorario: (Long) -> Unit,
    onEliminarHorario: (Long) -> Unit
) {

    var confirmarDispensacion by remember {
        mutableStateOf(false)
    }

    var mostrarDialogoHorario by remember {
        mutableStateOf(false)
    }

    var horarioEditando by remember {
        mutableStateOf<Long?>(null)
    }

    var horaElegida by remember {
        mutableStateOf("08:30")
    }

    var diasElegidos by remember {
        mutableStateOf(
            setOf("Lun", "Mar", "Mié", "Jue", "Vie")
        )
    }

    var errorHorario by remember {
        mutableStateOf("")
    }

    val contexto = LocalContext.current

    val diasSemana = listOf(
        "Lun", "Mar", "Mié", "Jue", "Vie", "Sáb", "Dom"
    )

    // Leer la ultima distancia recibida por BLE.
    val distanciaSensorCm = extraerDistanciaCm(respuestaArduino)

    // Calcular el porcentaje a partir de la distancia.
    val porcentajeSensor = distanciaSensorCm?.let {
        calcularNivelEstimado(it)
    }

    val distanciaTexto = distanciaSensorCm?.let {
        String.format(
            Locale.getDefault(),
            "%.1f cm",
            it
        )
    }

    // Clasificar el nivel estimado.
    val estadoNivel = when {
        porcentajeSensor == null -> "Sin medición"
        porcentajeSensor >= 70 -> "Nivel alto"
        porcentajeSensor >= 30 -> "Nivel medio"
        else -> "Nivel bajo"
    }

    // Color del indicador.
    val colorNivel = when {
        porcentajeSensor == null -> Color.Gray
        porcentajeSensor >= 70 -> Turquesa
        porcentajeSensor >= 30 -> Azul
        else -> MaterialTheme.colorScheme.error
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),

        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {

        Text(
            text = "Control del dispensador",
            fontSize = 26.sp,
            color = Azul
        )

        // -------------------------------------------------
        // TARJETA DEL SENSOR ULTRASONICO HC-SR04
        // -------------------------------------------------

        Card(
            colors = CardDefaults.cardColors(
                containerColor = Color.White
            ),
            shape = RoundedCornerShape(20.dp)
        ) {

            Column(
                modifier = Modifier.padding(18.dp),

                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {

                Text(
                    text = "Nivel aproximado de alimento",
                    fontSize = 19.sp,
                    color = Azul
                )

                Text(
                    text = if (arduinoConectado) {
                        "Sensor HC-SR04 · Conectado por BLE"
                    } else {
                        "Sensor HC-SR04 · Sin conexión BLE"
                    },

                    color = if (arduinoConectado) {
                        Turquesa
                    } else {
                        Color.Gray
                    },

                    fontSize = 13.sp
                )

                // Si Arduino no esta conectada.
                if (!arduinoConectado) {

                    Text(
                        text = "Conecta la Arduino desde la pantalla Inicio para recibir mediciones.",
                        color = Color.Gray
                    )

                    // Si el sensor no ha obtenido una lectura.
                } else if (respuestaArduino.contains("SIN_LECTURA")) {

                    Text(
                        text = "El sensor no obtuvo una lectura válida. Comprueba que no haya obstáculos o que el objeto esté dentro del rango de medición.",
                        color = MaterialTheme.colorScheme.error
                    )

                    // Si aun no llega la primera distancia.
                } else if (
                    distanciaTexto == null ||
                    porcentajeSensor == null
                ) {

                    Text(
                        text = "Esperando la primera medición del sensor...",
                        color = Color.Gray
                    )

                } else {

                    // Porcentaje y estado.
                    Row(
                        modifier = Modifier.fillMaxWidth(),

                        verticalAlignment = Alignment.Bottom,

                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {

                        Text(
                            text = "$porcentajeSensor%",
                            fontSize = 36.sp,
                            color = colorNivel
                        )

                        Text(
                            text = estadoNivel,
                            color = colorNivel,
                            fontSize = 15.sp
                        )
                    }

                    // Barra de progreso.
                    LinearProgressIndicator(
                        progress = {
                            porcentajeSensor / 100f
                        },

                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp),

                        color = colorNivel,

                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                    )

                    // Distancia detectada.
                    Text(
                        text = "Distancia detectada: $distanciaTexto",
                        fontSize = 15.sp,
                        color = Color.DarkGray
                    )
                }

                HorizontalDivider()

                Text(
                    text = "Estimación provisional: 30 cm = vacío y 5 cm = lleno. Debe calibrarse cuando se instale el recipiente real.",

                    fontSize = 12.sp,

                    color = Color.Gray
                )
            }
        }

        // -------------------------------------------------
        // CONTROL MANUAL DEL DISPENSADOR
        // -------------------------------------------------

        Card(
            colors = CardDefaults.cardColors(
                containerColor = Color.White
            ),

            shape = RoundedCornerShape(20.dp)
        ) {

            Column(
                modifier = Modifier.padding(18.dp),

                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {

                Text(
                    text = "Dispensador principal",
                    fontSize = 19.sp
                )

                Text(
                    "Nivel registrado en la aplicación: $nivelComida%"
                )

                Text(
                    "Estado: Listo para dispensar"
                )

                Button(
                    onClick = {
                        confirmarDispensacion = true
                    },

                    modifier = Modifier.fillMaxWidth(),

                    colors = ButtonDefaults.buttonColors(
                        containerColor = Turquesa
                    )
                ) {

                    Text(
                        text = "Dispensar ahora",
                        color = Color.White
                    )
                }

                Text(
                    text = "La operación de dispensación todavía se registra como simulación.",

                    fontSize = 12.sp,

                    color = Color.Gray
                )
            }
        }

        // -------------------------------------------------
        // SELECTOR DEL DISPOSITIVO
        // -------------------------------------------------

        OutlinedButton(
            onClick = onCambiarDispositivo,

            modifier = Modifier.fillMaxWidth()
        ) {

            Text(
                "Dispositivo de prueba: $dispositivo · Cambiar"
            )
        }

        Text(
            text = "Última actividad: $mensaje",
            fontSize = 13.sp
        )

        HorizontalDivider()

        // -------------------------------------------------
        // PROGRAMACION DE ALIMENTACION
        // -------------------------------------------------

        Text(
            text = "Programar alimentación",
            fontSize = 23.sp,
            color = Azul
        )

        Button(
            onClick = {

                horarioEditando = null
                horaElegida = "08:30"

                diasElegidos = setOf(
                    "Lun", "Mar", "Mié", "Jue", "Vie"
                )

                errorHorario = ""
                mostrarDialogoHorario = true
            },

            modifier = Modifier.fillMaxWidth(),

            colors = ButtonDefaults.buttonColors(
                containerColor = Azul
            )
        ) {

            Text("+ Agregar horario")
        }

        if (horarios.isEmpty()) {

            Text(
                text = "Todavía no hay horarios programados.",
                color = Color.Gray
            )
        }

        // Lista de horarios existentes.
        horarios.forEach { horario ->

            Card(
                colors = CardDefaults.cardColors(
                    containerColor = Color.White
                )
            ) {

                Column(
                    modifier = Modifier.padding(16.dp),

                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {

                    Row(
                        modifier = Modifier.fillMaxWidth(),

                        horizontalArrangement = Arrangement.SpaceBetween,

                        verticalAlignment = Alignment.CenterVertically
                    ) {

                        Text(
                            text = horario.hora,
                            fontSize = 25.sp,
                            color = Azul
                        )

                        Text(
                            text = if (horario.activo) {
                                "Activo"
                            } else {
                                "Inactivo"
                            },

                            color = if (horario.activo) {
                                Turquesa
                            } else {
                                Color.Gray
                            }
                        )
                    }

                    Text(
                        text = "Días: ${horario.dias.joinToString(", ")}"
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {

                        TextButton(
                            onClick = {

                                horarioEditando = horario.id
                                horaElegida = horario.hora
                                diasElegidos = horario.dias.toSet()

                                errorHorario = ""
                                mostrarDialogoHorario = true
                            }
                        ) {

                            Text("Editar")
                        }

                        TextButton(
                            onClick = {
                                onAlternarHorario(horario.id)
                            }
                        ) {

                            Text(
                                if (horario.activo) {
                                    "Desactivar"
                                } else {
                                    "Activar"
                                }
                            )
                        }

                        TextButton(
                            onClick = {
                                onEliminarHorario(horario.id)
                            }
                        ) {

                            Text("Eliminar")
                        }
                    }
                }
            }
        }

        Text(
            text = "Los horarios son simulados y no activan un dispensador físico.",

            fontSize = 12.sp,

            color = Color.Gray
        )
    }

    // -------------------------------------------------
    // CONFIRMACION DE DISPENSACION
    // -------------------------------------------------

    if (confirmarDispensacion) {

        AlertDialog(
            onDismissRequest = {
                confirmarDispensacion = false
            },

            title = {
                Text("Confirmar dispensación")
            },

            text = {
                Text("¿Deseas registrar una orden de dispensación?")
            },

            confirmButton = {

                TextButton(
                    onClick = {

                        onDispensar()
                        confirmarDispensacion = false
                    }
                ) {

                    Text("Confirmar")
                }
            },

            dismissButton = {

                TextButton(
                    onClick = {
                        confirmarDispensacion = false
                    }
                ) {

                    Text("Cancelar")
                }
            }
        )
    }

    // -------------------------------------------------
    // DIALOGO PARA CREAR O EDITAR HORARIOS
    // -------------------------------------------------

    if (mostrarDialogoHorario) {

        AlertDialog(
            onDismissRequest = {
                mostrarDialogoHorario = false
            },

            title = {

                Text(
                    if (horarioEditando == null) {
                        "Agregar horario"
                    } else {
                        "Editar horario"
                    }
                )
            },

            text = {

                Column(
                    modifier = Modifier
                        .heightIn(max = 400.dp)
                        .verticalScroll(rememberScrollState()),

                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {

                    Text("Hora de alimentación")

                    OutlinedButton(
                        onClick = {

                            val partes = horaElegida.split(":")

                            val horaInicial =
                                partes.getOrNull(0)?.toIntOrNull() ?: 8

                            val minutoInicial =
                                partes.getOrNull(1)?.toIntOrNull() ?: 30

                            TimePickerDialog(
                                contexto,

                                { _, hora, minuto ->

                                    horaElegida = String.format(
                                        Locale.getDefault(),
                                        "%02d:%02d",
                                        hora,
                                        minuto
                                    )
                                },

                                horaInicial,
                                minutoInicial,
                                true

                            ).show()
                        },

                        modifier = Modifier.fillMaxWidth()

                    ) {

                        Text("◷  $horaElegida")
                    }

                    Text("Repetir los días")

                    diasSemana.forEach { dia ->

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {

                                    diasElegidos =
                                        if (dia in diasElegidos) {
                                            diasElegidos - dia
                                        } else {
                                            diasElegidos + dia
                                        }
                                },

                            verticalAlignment = Alignment.CenterVertically
                        ) {

                            Checkbox(
                                checked = dia in diasElegidos,

                                onCheckedChange = { marcado ->

                                    diasElegidos =
                                        if (marcado) {
                                            diasElegidos + dia
                                        } else {
                                            diasElegidos - dia
                                        }
                                }
                            )

                            Text(dia)
                        }
                    }

                    if (errorHorario.isNotEmpty()) {

                        Text(
                            text = errorHorario,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },

            confirmButton = {

                TextButton(
                    onClick = {

                        if (diasElegidos.isEmpty()) {

                            errorHorario =
                                "Selecciona al menos un día."

                        } else {

                            val diasOrdenados =
                                diasSemana.filter {
                                    it in diasElegidos
                                }

                            onGuardarHorario(
                                horarioEditando,
                                horaElegida,
                                diasOrdenados
                            )

                            mostrarDialogoHorario = false
                        }
                    }
                ) {

                    Text("Guardar")
                }
            },

            dismissButton = {

                TextButton(
                    onClick = {
                        mostrarDialogoHorario = false
                    }
                ) {

                    Text("Cancelar")
                }
            }
        )
    }
}
