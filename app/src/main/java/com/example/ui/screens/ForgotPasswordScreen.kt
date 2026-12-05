package com.example.ui.screens

import android.app.Activity
import android.util.Patterns
import com.example.ui.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.testTag
import com.example.R
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.Screen
import com.example.ui.YouSnapViewModel
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForgotPasswordScreen(
    viewModel: YouSnapViewModel
) {
    val context = LocalContext.current
    var email by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmNewPassword by remember { mutableStateOf("") }
    
    var newPasswordVisible by remember { mutableStateOf(false) }
    var confirmNewPasswordVisible by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    var errorDialogText by remember { mutableStateOf<String?>(null) }
    var successDialogText by remember { mutableStateOf<String?>(null) }
    var pendingResetEmail by remember { mutableStateOf("") }
    var pendingResetPassword by remember { mutableStateOf("") }

    val googleSignInClient = remember(context) {
        val gsoBuilder = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestProfile()

        val defaultClientId = "87251634633-uc5e77coc96arckiac2si98e0ims7qfm.apps.googleusercontent.com"
        val webClientIdResId = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
        val webClientId = if (webClientIdResId != 0) {
            try {
                context.getString(webClientIdResId)
            } catch (_: Throwable) {
                defaultClientId
            }
        } else {
            defaultClientId
        }
        if (webClientId.isNotBlank()) {
            gsoBuilder.requestIdToken(webClientId)
        }
        GoogleSignIn.getClient(context, gsoBuilder.build())
    }

    val googleVerifyLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK || result.data == null) {
            isLoading = false
            errorDialogText = "Google verification canceled. Please select your registered Gmail ($pendingResetEmail) to save the new password."
            return@rememberLauncherForActivityResult
        }

        try {
            val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
            val account = task.getResult(ApiException::class.java)
            val selectedEmail = account?.email?.trim()?.lowercase().orEmpty()
            val idToken = account?.idToken

            if (selectedEmail.isBlank()) {
                isLoading = false
                errorDialogText = "Could not read your Google email. Please try again."
                return@rememberLauncherForActivityResult
            }

            if (selectedEmail != pendingResetEmail) {
                try { googleSignInClient.signOut() } catch (_: Throwable) {}
                isLoading = false
                errorDialogText = "Selected Google account ($selectedEmail) does not match $pendingResetEmail. Please select $pendingResetEmail."
                return@rememberLauncherForActivityResult
            }

            viewModel.completeForgotPasswordWithGoogleToken(
                email = pendingResetEmail,
                newPassword = pendingResetPassword,
                idToken = idToken,
                onSuccess = { message ->
                    try { googleSignInClient.signOut() } catch (_: Throwable) {}
                    isLoading = false
                    Toast.makeText(context, "Password updated successfully!", Toast.LENGTH_LONG).show()
                    successDialogText = message
                },
                onError = { error ->
                    try { googleSignInClient.signOut() } catch (_: Throwable) {}
                    isLoading = false
                    errorDialogText = error
                }
            )
        } catch (e: ApiException) {
            isLoading = false
            errorDialogText = "Google verification failed (code ${e.statusCode}). Please try again."
        } catch (e: Throwable) {
            isLoading = false
            errorDialogText = "Google verification failed: ${e.localizedMessage ?: "Please try again."}"
        }
    }

    fun launchGoogleVerification(targetEmail: String, targetPassword: String) {
        pendingResetEmail = targetEmail.trim().lowercase()
        pendingResetPassword = targetPassword
        isLoading = true
        try {
            googleSignInClient.signOut().addOnCompleteListener {
                try {
                    googleVerifyLauncher.launch(googleSignInClient.signInIntent)
                } catch (e: Throwable) {
                    isLoading = false
                    errorDialogText = "Could not open Google verification: ${e.localizedMessage ?: "Please try again."}"
                }
            }
        } catch (e: Throwable) {
            isLoading = false
            errorDialogText = "Could not open Google verification: ${e.localizedMessage ?: "Please try again."}"
        }
    }

    // Soft Grey-Blue Gradient Background
    val backgroundGradient = Brush.verticalGradient(
        colors = listOf(
            Color(0xFFEAEFF5), // Light Slate Grey/Blue
            Color(0xFFDCE3ED)  // Soft Grey-Blue
        )
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundGradient)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(top = 40.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            
            // 1. HEADER: Logo, Camera Icon, and Tagline (Consistency)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // YouSnap official logo in a round circular frame
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .shadow(elevation = 4.dp, shape = CircleShape)
                        .clip(CircleShape)
                        .background(Color.White)
                        .border(1.5.dp, Color(0xFF0095F6), CircleShape)
                        .testTag("forgot_password_app_logo"),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_splash_logo),
                        contentDescription = "YouSnap Logo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "You",
                        color = Color(0xFF0F2C59), // Navy
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.SansSerif
                    )
                    Text(
                        text = "Snap",
                        color = Color(0xFFFF9F1C),
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.SansSerif
                    )
                }

                Text(
                    text = "Video Sharing Platform",
                    color = Color(0xFF495057), // Dark Gray
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.5.sp
                )
            }

            // 2. MAIN RESET PASSWORD CARD
            Card(
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .border(1.dp, Color(0xFFCFD8DC), RoundedCornerShape(24.dp)),
                elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                shape = RoundedCornerShape(24.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Card Title in Bold Blue
                    Text(
                        text = "Reset Password",
                        color = Color(0xFF0F2C59),
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    
                    // Card Subtitle in Gray
                    Text(
                        text = "Enter your registered email and new password to reset",
                        color = Color(0xFF64748B),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    // Field 1: Registered Email Address (completely rounded, leading Mail icon)
                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it },
                        placeholder = { Text("Registered Email Address", color = Color(0xFF888888), fontSize = 13.sp) },
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, color = Color(0xFF1E293B)),
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Email,
                                contentDescription = null,
                                tint = Color(0xFF0F2C59),
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        singleLine = true,
                        enabled = !isLoading,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        shape = RoundedCornerShape(50),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Color.White,
                            unfocusedContainerColor = Color.White,
                            disabledContainerColor = Color.White,
                            focusedBorderColor = Color(0xFF0F2C59),
                            unfocusedBorderColor = Color(0xFF0F2C59), // Prominent Dark Blue Border
                            focusedTextColor = Color(0xFF1E293B),
                            unfocusedTextColor = Color(0xFF1E293B)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("forgot_email_input")
                    )

                    // Field 2: New Password (completely rounded, leading Lock icon, trailing Eye toggle)
                    OutlinedTextField(
                        value = newPassword,
                        onValueChange = { newPassword = it },
                        placeholder = { Text("New Password", color = Color(0xFF888888), fontSize = 13.sp) },
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, color = Color(0xFF1E293B)),
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = Color(0xFF0F2C59),
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        trailingIcon = {
                            IconButton(onClick = { newPasswordVisible = !newPasswordVisible }) {
                                Icon(
                                    imageVector = if (newPasswordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                    contentDescription = "Toggle password visibility",
                                    tint = Color(0xFF0F2C59),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        },
                        singleLine = true,
                        enabled = !isLoading,
                        visualTransformation = if (newPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        shape = RoundedCornerShape(50),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Color.White,
                            unfocusedContainerColor = Color.White,
                            disabledContainerColor = Color.White,
                            focusedBorderColor = Color(0xFF0F2C59),
                            unfocusedBorderColor = Color(0xFF0F2C59), // Prominent Dark Blue Border
                            focusedTextColor = Color(0xFF1E293B),
                            unfocusedTextColor = Color(0xFF1E293B)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("forgot_new_password_input")
                    )

                    // Field 3: Confirm New Password (completely rounded, leading Lock icon, trailing Eye toggle)
                    OutlinedTextField(
                        value = confirmNewPassword,
                        onValueChange = { confirmNewPassword = it },
                        placeholder = { Text("Confirm New Password", color = Color(0xFF888888), fontSize = 13.sp) },
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, color = Color(0xFF1E293B)),
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = Color(0xFF0F2C59),
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        trailingIcon = {
                            IconButton(onClick = { confirmNewPasswordVisible = !confirmNewPasswordVisible }) {
                                Icon(
                                    imageVector = if (confirmNewPasswordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                    contentDescription = "Toggle password visibility",
                                    tint = Color(0xFF0F2C59),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        },
                        singleLine = true,
                        enabled = !isLoading,
                        visualTransformation = if (confirmNewPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        shape = RoundedCornerShape(50),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Color.White,
                            unfocusedContainerColor = Color.White,
                            disabledContainerColor = Color.White,
                            focusedBorderColor = Color(0xFF0F2C59),
                            unfocusedBorderColor = Color(0xFF0F2C59), // Prominent Dark Blue Border
                            focusedTextColor = Color(0xFF1E293B),
                            unfocusedTextColor = Color(0xFF1E293B)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("forgot_confirm_password_input")
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    // Save Button: Orange Gradient Pill Button "Save Password →"
                    Button(
                        onClick = {
                            if (isLoading) return@Button
                            val emailTrimmed = email.trim().lowercase()
                            val passTrimmed = newPassword.trim()
                            val confirmTrimmed = confirmNewPassword.trim()

                            if (emailTrimmed.isEmpty() || passTrimmed.isEmpty() || confirmTrimmed.isEmpty()) {
                                errorDialogText = "Please fill in all fields!"
                            } else if (!Patterns.EMAIL_ADDRESS.matcher(emailTrimmed).matches()) {
                                errorDialogText = "Please enter a valid registered Gmail address!"
                            } else if (passTrimmed.length < 6) {
                                errorDialogText = "Password must be at least 6 characters!"
                            } else if (passTrimmed != confirmTrimmed) {
                                errorDialogText = "Password Mismatch!"
                            } else if (viewModel.isCurrentUserMatchingEmail(emailTrimmed)) {
                                isLoading = true
                                viewModel.resetPassword(
                                    email = emailTrimmed,
                                    newPassword = passTrimmed,
                                    onSuccess = { message ->
                                        isLoading = false
                                        Toast.makeText(context, "Password updated successfully!", Toast.LENGTH_LONG).show()
                                        successDialogText = message
                                    },
                                    onReauthRequired = {
                                        launchGoogleVerification(emailTrimmed, passTrimmed)
                                    },
                                    onError = { error ->
                                        isLoading = false
                                        errorDialogText = error
                                    }
                                )
                            } else {
                                launchGoogleVerification(emailTrimmed, passTrimmed)
                            }
                        },
                        enabled = !isLoading,
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                        contentPadding = PaddingValues(),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .shadow(4.dp, RoundedCornerShape(50))
                            .testTag("forgot_save_password_button")
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.horizontalGradient(
                                        colors = listOf(
                                            Color(0xFFFF3D00), // Intense Orange Red
                                            Color(0xFFFF8F00)  // Gold Amber Orange
                                        )
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isLoading) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(20.dp)
                                )
                            } else {
                                Text(
                                    text = "Save Password →",
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Remember your password? ",
                    color = Color(0xFF0F172A), // Dark Navy Blue
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Log In",
                    color = Color(0xFF0D47A1), // Blue Color
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    textDecoration = TextDecoration.Underline,
                    modifier = Modifier.clickable {
                        viewModel.navigateBack()
                    }
                )
            }
        }
    }

    // Render Material 3 Custom Alert Validation Error Dialog
    if (errorDialogText != null) {
        AlertDialog(
            onDismissRequest = { errorDialogText = null },
            title = { Text("Error", fontWeight = FontWeight.Bold, color = Color(0xFFD32F2F)) },
            text = { Text(errorDialogText ?: "", fontSize = 14.sp) },
            confirmButton = {
                TextButton(onClick = { errorDialogText = null }) {
                    Text("OK", fontWeight = FontWeight.Bold, color = Color(0xFF0F2C59))
                }
            },
            shape = RoundedCornerShape(16.dp),
            containerColor = Color.White
        )
    }

    // Render Success Confirmation Dialog
    if (successDialogText != null) {
        AlertDialog(
            onDismissRequest = {
                successDialogText = null
                viewModel.navigateBack()
            },
            title = { Text("Password Updated", fontWeight = FontWeight.Bold, color = Color(0xFF1B8E42)) },
            text = { Text(successDialogText ?: "", fontSize = 14.sp) },
            confirmButton = {
                TextButton(
                    onClick = {
                        successDialogText = null
                        viewModel.navigateBack()
                    }
                ) {
                    Text("Log In", fontWeight = FontWeight.Bold, color = Color(0xFF0F2C59))
                }
            },
            shape = RoundedCornerShape(16.dp),
            containerColor = Color.White
        )
    }
}
