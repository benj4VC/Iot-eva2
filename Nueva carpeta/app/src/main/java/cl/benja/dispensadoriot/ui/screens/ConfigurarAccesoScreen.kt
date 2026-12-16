package cl.benja.dispensadoriot.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

@Composable
fun ConfigurarAccesoScreen(
    onGuardarPin: (String) -> Unit,
    guardando: Boolean,
    error: String
) {
    var pin by remember { mutableStateOf("") }
    var confirmarPin by remember { mutableStateOf("") }

    val pinValido =
        pin.length == 6 && pin.all { it.isDigit() }

    val confirmacionValida =
        confirmarPin.length == 6 && confirmarPin == pin

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "Configurar acceso",
            style = MaterialTheme.typography.headlineMedium
        )

        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = "Crea un PIN de seguridad de seis dígitos. " +
                    "Este código será solicitado para acceder al dispensador.",
            style = MaterialTheme.typography.bodyLarge
        )

        Spacer(modifier = Modifier.height(28.dp))

        OutlinedTextField(
            value = pin,
            onValueChange = {
                if (it.length <= 6 && it.all(Char::isDigit)) {
                    pin = it
                }
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Nuevo PIN") },
            placeholder = { Text("Ingresa 6 números") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.NumberPassword
            ),
            shape = RoundedCornerShape(12.dp)
        )

        Spacer(modifier = Modifier.height(16.dp))

        OutlinedTextField(
            value = confirmarPin,
            onValueChange = {
                if (it.length <= 6 && it.all(Char::isDigit)) {
                    confirmarPin = it
                }
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Confirmar PIN") },
            placeholder = { Text("Repite los 6 números") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.NumberPassword
            ),
            shape = RoundedCornerShape(12.dp)
        )

        Spacer(modifier = Modifier.height(12.dp))

        if (pin.isNotEmpty() && !pinValido) {
            Text(
                text = "El PIN debe contener exactamente 6 dígitos.",
                color = MaterialTheme.colorScheme.error
            )
        }

        if (confirmarPin.isNotEmpty() && !confirmacionValida) {
            Text(
                text = "Los PIN no coinciden.",
                color = MaterialTheme.colorScheme.error
            )
        }

        if (error.isNotBlank()) {
            Text(
                text = error,
                color = MaterialTheme.colorScheme.error
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        Button(
            onClick = { onGuardarPin(pin) },
            enabled = pinValido && confirmacionValida && !guardando,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            if (guardando) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.dp
                )
            } else {
                Text("Guardar PIN")
            }
        }
    }
}