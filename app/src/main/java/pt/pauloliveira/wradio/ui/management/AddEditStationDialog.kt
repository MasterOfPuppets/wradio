package pt.pauloliveira.wradio.ui.management

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import pt.pauloliveira.wradio.R
import pt.pauloliveira.wradio.domain.model.Station
import pt.pauloliveira.wradio.ui.common.StationLogo

@Composable
fun AddEditStationDialog(
    stationToEdit: Station? = null,
    onLoadLogoFromUri: suspend (Uri) -> ByteArray?,
    onLoadLogoFromUrl: suspend (String) -> ByteArray?,
    onDismiss: () -> Unit,
    onSave: (name: String, url: String, logoBlob: ByteArray?) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var logoBlob by remember { mutableStateOf<ByteArray?>(null) }
    var logoUrlInput by remember { mutableStateOf("") }
    var isLoadingLogo by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()

    fun replaceLogo(load: suspend () -> ByteArray?) {
        scope.launch {
            isLoadingLogo = true
            load()?.let { logoBlob = it }
            isLoadingLogo = false
        }
    }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) replaceLogo { onLoadLogoFromUri(uri) }
    }

    val isUrlValid by remember(url) {
        derivedStateOf {
            url.isNotBlank()
        }
    }

    val canSave by remember(name, url, isUrlValid) {
        derivedStateOf {
            name.isNotBlank() && url.isNotBlank() && isUrlValid
        }
    }

    LaunchedEffect(stationToEdit) {
        if (stationToEdit != null) {
            name = stationToEdit.name
            url = stationToEdit.streamUrl
            logoBlob = stationToEdit.logoBlob
        } else {
            name = ""
            url = ""
            logoBlob = null
        }
        logoUrlInput = ""
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            val titleRes =
                if (stationToEdit == null) R.string.dialog_title_add else R.string.dialog_title_edit
            Text(text = stringResource(titleRes))
        },
        text = {
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StationLogo(
                        logoBlob = logoBlob,
                        uuid = stationToEdit?.uuid ?: "new",
                        modifier = Modifier.size(64.dp),
                        shape = RoundedCornerShape(8.dp)
                    )

                    Spacer(modifier = Modifier.width(12.dp))

                    TextButton(onClick = { imagePickerLauncher.launch("image/*") }) {
                        Text(stringResource(R.string.action_choose_gallery))
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = logoUrlInput,
                        onValueChange = { logoUrlInput = it },
                        label = { Text(stringResource(R.string.dialog_label_logo_url)) },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                    )

                    Spacer(modifier = Modifier.width(8.dp))

                    if (isLoadingLogo) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                    } else {
                        TextButton(
                            onClick = { replaceLogo { onLoadLogoFromUrl(logoUrlInput) } },
                            enabled = logoUrlInput.isNotBlank()
                        ) {
                            Text(stringResource(R.string.action_load_logo))
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.dialog_label_name)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
                )

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it.trim() },
                    label = { Text(stringResource(R.string.dialog_label_url)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    isError = !isUrlValid && url.isNotEmpty(),
                    supportingText = {
                        if (!isUrlValid && url.isNotEmpty()) {
                            Text(stringResource(R.string.error_invalid_url))
                        }
                    }
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (canSave) {
                        onSave(name, url, logoBlob)
                    }
                },
                enabled = canSave
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}