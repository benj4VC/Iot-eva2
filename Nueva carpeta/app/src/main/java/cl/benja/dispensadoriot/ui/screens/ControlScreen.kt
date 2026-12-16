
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

@Suppress("UNUSED_PARAMETER")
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
    onCerrarCompuerta: () -> Unit,
    onSincronizarHorarios: () -> Unit,

    onGuardarHorario: (Long?, String, List<String>) -> Unit,
    onAlternarHorario: (Long) -> Unit,
    onEliminarHorario: (Long) -> Unit
) {

    // =================================================
    // ESTADOS DE LA PANTALLA
    // =================================================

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
        "Lun",
        "Mar",
        "Mié",
        "Jue",
        "Vie",
        "Sáb",
        "Dom"
    )

    // =================================================
    // INTERFAZ PRINCIPAL
    // =================================================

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

        // =================================================
        // ESTADO DE CONEXION
        // =================================================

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
                    text = "Estado de conexión",
                    fontSize = 19.sp,
                    color = Azul
                )

                Text(
                    text = if (arduinoConectado) {
                        "Arduino conectada por BLE"
                    } else {
                        "Arduino sin conexión"
                    },
                    color = if (arduinoConectado) {
                        Turquesa
                    } else {
                        MaterialTheme.colorScheme.error
                    }
                )

                if (respuestaArduino.isNotBlank()) {

                    HorizontalDivider()

                    Text(
                        text = respuestaArduino,
                        color = Color.DarkGray,
                        fontSize = 13.sp
                    )
                }
            }
        }

        // =================================================
        // CONTROL MANUAL DE LA COMPUERTA
        // =================================================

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
                    text = "Control manual",
                    fontSize = 19.sp,
                    color = Azul
                )

                Text(
                    text = "Puedes activar la dispensación desde la aplicación sin esperar a que el sensor detecte proximidad.",
                    fontSize = 13.sp,
                    color = Color.Gray
                )

                // -----------------------------------------
                // ABRIR COMPUERTA
                // -----------------------------------------

                Button(
                    onClick = {
                        confirmarDispensacion = true
                    },

                    enabled = arduinoConectado,

                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),

                    colors = ButtonDefaults.buttonColors(
                        containerColor = Turquesa
                    )
                ) {

                    Text(
                        text = "Dispensar ahora",
                        color = Color.White
                    )
                }

                // -----------------------------------------
                // CERRAR COMPUERTA
                // -----------------------------------------

                OutlinedButton(
                    onClick = onCerrarCompuerta,

                    enabled = arduinoConectado,

                    modifier = Modifier.fillMaxWidth()
                ) {

                    Text("Cerrar compuerta")
                }

                Text(
                    text = "La activación manual utiliza el mismo servo que la detección automática del HC-SR04.",

                    fontSize = 12.sp,
                    color = Color.Gray
                )
            }
        }

        // =================================================
        // CONFIRMACION DE DISPENSACION
        // =================================================

        // =================================================
        // SINCRONIZACION DE HORARIOS
        // =================================================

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
                    text = "Sincronización de horarios",
                    fontSize = 19.sp,
                    color = Azul
                )

                Text(
                    text = "Envía los horarios guardados en Firebase al Arduino. El reloj RTC ejecutará las alarmas aunque el celular esté desconectado.",
                    fontSize = 13.sp,
                    color = Color.Gray
                )

                Button(
                    onClick = onSincronizarHorarios,

                    enabled = arduinoConectado,

                    modifier = Modifier.fillMaxWidth(),

                    colors = ButtonDefaults.buttonColors(
                        containerColor = Azul
                    )
                ) {

                    Text(
                        text = "Sincronizar horarios con Arduino",
                        color = Color.White
                    )
                }

                Text(
                    text = "Capacidad del Arduino: máximo 8 horarios.",

                    fontSize = 12.sp,
                    color = Color.Gray
                )
            }
        }

        // =================================================
        // SELECTOR DEL DISPOSITIVO
        // =================================================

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

        // =================================================
        // PROGRAMACION DE ALIMENTACION
        // =================================================

        Text(
            text = "Programar alimentación",
            fontSize = 23.sp,
            color = Azul
        )

        Text(
            text = "Configura las horas y los días en que deseas que el dispensador active la compuerta automáticamente.",

            fontSize = 13.sp,
            color = Color.Gray
        )

        // ---------------------------------------------
        // AGREGAR HORARIO
        // ---------------------------------------------

        Button(
            onClick = {

                horarioEditando = null
                horaElegida = "08:30"

                diasElegidos = setOf(
                    "Lun",
                    "Mar",
                    "Mié",
                    "Jue",
                    "Vie"
                )

                errorHorario = ""
                mostrarDialogoHorario = true
            },

            enabled = horarios.size < 8,

            modifier = Modifier.fillMaxWidth(),

            colors = ButtonDefaults.buttonColors(
                containerColor = Azul
            )
        ) {

            Text("+ Agregar horario")
        }

        if (horarios.size >= 8) {

            Text(
                text = "Has alcanzado el máximo de 8 horarios del Arduino.",
                color = MaterialTheme.colorScheme.error,
                fontSize = 12.sp
            )
        }

        // =================================================
        // LISTA DE HORARIOS
        // =================================================

        if (horarios.isEmpty()) {

            Text(
                text = "Todavía no hay horarios programados.",
                color = Color.Gray
            )
        }

        horarios.forEach { horario ->

            Card(
                colors = CardDefaults.cardColors(
                    containerColor = Color.White
                ),

                shape = RoundedCornerShape(16.dp)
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

                    HorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),

                        horizontalArrangement = Arrangement.SpaceEvenly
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
                            },

                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            )
                        ) {

                            Text("Eliminar")
                        }
                    }
                }
            }
        }

        Text(
            text = "Los horarios se almacenan en Firebase. Después de modificarlos, sincronízalos con Arduino para que puedan ejecutarse mediante el RTC.",

            fontSize = 12.sp,
            color = Color.Gray
        )
    }

    // =================================================
    // DIALOGO DE CONFIRMACION DE DISPENSACION
    // =================================================

    if (confirmarDispensacion) {

        AlertDialog(
            onDismissRequest = {
                confirmarDispensacion = false
            },

            title = {
                Text("Confirmar dispensación")
            },

            text = {
                Text(
                    "¿Deseas abrir la compuerta del dispensador ahora?"
                )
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

    // =================================================
    // DIALOGO PARA CREAR O EDITAR HORARIOS
    // =================================================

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
