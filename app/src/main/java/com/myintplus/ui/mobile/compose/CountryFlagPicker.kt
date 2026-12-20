package com.myintplus.ui.mobile.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.myintplus.R
import com.myintplus.util.CountryCatalog

@Composable
fun CountryFlagSelectorField(
    selectedCountryCode: String?,
    onCountrySelected: (String?) -> Unit,
    modifier: Modifier = Modifier,
    label: String = stringResource(R.string.admin_country_flag_label),
) {
    var showPicker by remember { mutableStateOf(false) }
    val selectedOption = remember(selectedCountryCode) {
        CountryCatalog.findByCode(selectedCountryCode)
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF1C1C22),
        border = BorderStroke(1.dp, IosSeparatorDark),
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable { showPicker = true }
            .testTag("country_flag_selector_button"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (selectedOption != null) {
                CircularCountryFlag(countryCode = selectedOption.code, size = 28.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = label,
                        fontSize = 10.5.sp,
                        color = IosGray,
                        maxLines = 1,
                    )
                    Text(
                        text = "${selectedOption.nameTr} (${selectedOption.code})",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF2B2E36)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "—",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = IosGray,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = label,
                        fontSize = 10.5.sp,
                        color = IosGray,
                        maxLines = 1,
                    )
                    Text(
                        text = stringResource(R.string.admin_country_flag_none),
                        fontSize = 14.sp,
                        color = Color.White.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Icon(
                painter = painterResource(R.drawable.ic_search_24dp),
                contentDescription = stringResource(R.string.admin_country_flag_search_hint),
                tint = IosGray,
                modifier = Modifier.size(18.dp),
            )
        }
    }

    if (showPicker) {
        CountryFlagPickerDialog(
            selectedCountryCode = selectedCountryCode,
            onDismiss = { showPicker = false },
            onSelect = { code ->
                showPicker = false
                onCountrySelected(code)
            },
        )
    }
}

@Composable
fun CountryFlagPickerDialog(
    selectedCountryCode: String?,
    onDismiss: () -> Unit,
    onSelect: (String?) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query) { CountryCatalog.search(query) }
    val normalizedSelected = remember(selectedCountryCode) {
        CountryCatalog.normalizeCode(selectedCountryCode)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = IosCardDark,
        titleContentColor = Color.White,
        title = {
            Text(
                text = stringResource(R.string.admin_country_flag_picker_title),
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = stringResource(R.string.admin_country_flag_search_hint),
                            color = IosGray,
                            fontSize = 13.5.sp,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_search_24dp),
                            contentDescription = null,
                            tint = IosGray,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = IosBlue,
                        unfocusedBorderColor = IosSeparatorDark,
                        cursorColor = IosBlue,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("country_flag_search_input"),
                )

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 340.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    item(key = "__none__") {
                        val isNone = normalizedSelected == null
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isNone) IosBlue.copy(alpha = 0.16f) else Color.Transparent)
                                .clickable { onSelect(null) }
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                                .testTag("country_flag_option_none"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF2B2E36)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("—", color = IosGray, fontWeight = FontWeight.Bold)
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = stringResource(R.string.admin_country_flag_none),
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = if (isNone) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.weight(1f),
                            )
                            if (isNone) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_fab_check),
                                    contentDescription = null,
                                    tint = IosBlue,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }

                    items(filtered, key = { it.code }) { option ->
                        val isSelected = option.code == normalizedSelected
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isSelected) IosBlue.copy(alpha = 0.16f) else Color.Transparent)
                                .clickable { onSelect(option.code) }
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                                .testTag("country_flag_option_${option.code}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularCountryFlag(countryCode = option.code, size = 28.dp)
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = option.nameTr,
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${option.nameEn} • ${option.code}",
                                    color = IosGray,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (isSelected) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_fab_check),
                                    contentDescription = null,
                                    tint = IosBlue,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel), color = IosGray)
            }
        },
    )
}
