package com.example.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import java.security.MessageDigest
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.example.R
import com.example.ui.Screen
import com.example.ui.YouSnapViewModel
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.auth.api.signin.GoogleSignInStatusCodes
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.CustomCredential
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.AuthResult
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.OAuthProvider
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun getAppSigningSha1(context: Context): String {
    return try {
        val packageManager = context.packageManager
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_SIGNING_CERTIFICATES
            )
            info.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            val info = packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_SIGNATURES
            )
            @Suppress("DEPRECATION")
            info.signatures
        }
        val certBytes = signatures?.firstOrNull()?.toByteArray() ?: return "Unavailable"
        val digest = MessageDigest.getInstance("SHA-1").digest(certBytes)
        digest.joinToString(":") { "%02X".format(it) }
    } catch (_: Throwable) {
        "Unavailable"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(
    viewModel: YouSnapViewModel,
    onLoginSuccess: () -> Unit
) {
    val context = LocalContext.current

    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var errorDialogText by remember { mutableStateOf<String?>(null) }
    var browserFallbackPromptText by remember { mutableStateOf<String?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var launchedFallbackFromCredentialManager by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    fun attachFirebaseOAuthTaskListeners(authTask: Task<AuthResult>) {
        authTask
            .addOnSuccessListener { authResult ->
                val signedInUser = authResult.user ?: FirebaseAuth.getInstance().currentUser
                if (signedInUser == null) {
                    viewModel.cancelExternalGoogleSignIn()
                    isLoading = false
                    errorDialogText = "Google sign-in completed, but your account details were unavailable. Please try again."
                } else {
                    viewModel.handleFirebaseGoogleAuthResult(
                        signedInUser = signedInUser,
                        onSuccess = {
                            isLoading = false
                            onLoginSuccess()
                        },
                        onError = { err ->
                            isLoading = false
                            errorDialogText = err
                        }
                    )
                }
            }
            .addOnFailureListener { err ->
                viewModel.cancelExternalGoogleSignIn()
                isLoading = false
                android.util.Log.e("LoginScreen", "Firebase OAuthProvider Google Sign-In failed: ${err.message}", err)
                errorDialogText = "Google Sign-In failed: ${err.localizedMessage ?: "Please check your internet connection and try again."}"
            }
            .addOnCanceledListener {
                viewModel.cancelExternalGoogleSignIn()
                isLoading = false
                Toast.makeText(context, "Google Sign-In was cancelled.", Toast.LENGTH_SHORT).show()
            }
    }

    fun launchWebGoogleSignIn(activity: Activity) {
        try {
            viewModel.prepareExternalGoogleSignIn()
            isLoading = true
            browserFallbackPromptText = null
            val provider = OAuthProvider.newBuilder("google.com")
                .addCustomParameter("prompt", "select_account")
                .build()
            val task = FirebaseAuth.getInstance()
                .startActivityForSignInWithProvider(activity, provider)
            attachFirebaseOAuthTaskListeners(task)
        } catch (e: Throwable) {
            viewModel.cancelExternalGoogleSignIn()
            isLoading = false
            android.util.Log.e("LoginScreen", "Unable to launch browser Google Sign-In: ${e.message}", e)
            errorDialogText = "Google Sign-In failed: ${e.localizedMessage ?: "Please try again."}"
        }
    }

    LaunchedEffect(Unit) {
        try {
            val pendingTask = FirebaseAuth.getInstance().pendingAuthResult
            if (pendingTask != null) {
                viewModel.prepareExternalGoogleSignIn()
                isLoading = true
                attachFirebaseOAuthTaskListeners(pendingTask)
            }
        } catch (_: Throwable) {
        }
    }

    val webClientId = remember(context) {
        val defaultClientId = "87251634633-uc5e77coc96arckiac2si98e0ims7qfm.apps.googleusercontent.com"
        try {
            context.getString(R.string.default_web_client_id).takeIf { it.isNotBlank() } ?: defaultClientId
        } catch (_: Throwable) {
            val webClientIdResId = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
            if (webClientIdResId != 0) {
                try {
                    context.getString(webClientIdResId).takeIf { it.isNotBlank() } ?: defaultClientId
                } catch (_: Throwable) {
                    defaultClientId
                }
            } else {
                defaultClientId
            }
        }
    }
    val credentialManager = remember(context) { CredentialManager.create(context) }

    // Legacy Google Sign-In Client (used as fallback when Credential Manager is unavailable)
    val googleSignInClient = remember(context, webClientId) {
        val gsoBuilder = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestProfile()
        if (webClientId.isNotBlank()) {
            gsoBuilder.requestIdToken(webClientId)
        }
        GoogleSignIn.getClient(context, gsoBuilder.build())
    }

    // Legacy Google Sign-In Activity Result Launcher
    val googleSignInLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val wasFallback = launchedFallbackFromCredentialManager
        launchedFallbackFromCredentialManager = false
        val activity = context.findActivity()
        val intentData = result.data
        if (intentData == null) {
            android.util.Log.w("LoginScreen", "Google Sign-In returned null data (resultCode=${result.resultCode}, wasFallback=$wasFallback)")
            if (result.resultCode != Activity.RESULT_CANCELED && activity != null) {
                launchWebGoogleSignIn(activity)
            } else {
                isLoading = false
                browserFallbackPromptText =
                    "Google Play Services did not complete Sign-In (Active SHA-1: ${getAppSigningSha1(context)}). Tap 'Continue via Browser' to sign in directly with your Gmail account."
            }
            return@rememberLauncherForActivityResult
        }

        try {
            val task = GoogleSignIn.getSignedInAccountFromIntent(intentData)
            val account = try {
                task.getResult(ApiException::class.java)
            } catch (e: ApiException) {
                android.util.Log.e("LoginScreen", "ApiException in GoogleSignIn (${e.statusCode}): ${e.message}", e)
                when (e.statusCode) {
                    GoogleSignInStatusCodes.SIGN_IN_CANCELLED -> {
                        if (result.resultCode != Activity.RESULT_CANCELED && activity != null) {
                            launchWebGoogleSignIn(activity)
                        } else {
                            isLoading = false
                            browserFallbackPromptText =
                                "Google Sign-In returned cancelled (code 12501). If you selected a Gmail account and stayed on this screen, tap 'Continue via Browser' to sign in directly with Gmail."
                        }
                    }
                    CommonStatusCodes.CANCELED,
                    CommonStatusCodes.DEVELOPER_ERROR,
                    GoogleSignInStatusCodes.SIGN_IN_FAILED,
                    CommonStatusCodes.INTERNAL_ERROR -> {
                        if (activity != null) {
                            android.util.Log.w("LoginScreen", "Legacy Google Sign-In failed with code ${e.statusCode}; launching browser OAuth fallback")
                            launchWebGoogleSignIn(activity)
                        } else {
                            isLoading = false
                            val sha1 = getAppSigningSha1(context)
                            errorDialogText = "Google Sign-In failed (code ${e.statusCode}). Verify SHA-1 ($sha1) in Firebase Console and try again."
                        }
                    }
                    CommonStatusCodes.NETWORK_ERROR -> {
                        isLoading = false
                        errorDialogText = "Network error during Google Sign-In. Please check your internet connection and try again."
                    }
                    else -> {
                        if (activity != null) {
                            launchWebGoogleSignIn(activity)
                        } else {
                            isLoading = false
                            errorDialogText = "Google Sign-In failed (code ${e.statusCode}): ${e.localizedMessage ?: "Please try again."}"
                        }
                    }
                }
                return@rememberLauncherForActivityResult
            } catch (e: Throwable) {
                android.util.Log.e("LoginScreen", "Error in getSignedInAccountFromIntent: ${e.message}", e)
                if (activity != null) {
                    launchWebGoogleSignIn(activity)
                } else {
                    isLoading = false
                    errorDialogText = "Google Sign-In failed: ${e.localizedMessage ?: "Please try again."}"
                }
                return@rememberLauncherForActivityResult
            }

            val email = account?.email.orEmpty().trim()
            val idToken = account?.idToken
            if (idToken.isNullOrBlank()) {
                if (activity != null) {
                    android.util.Log.w("LoginScreen", "Legacy Google Sign-In returned blank idToken; launching browser OAuth fallback")
                    launchWebGoogleSignIn(activity)
                } else {
                    isLoading = false
                    val sha1 = getAppSigningSha1(context)
                    errorDialogText = "Google Sign-In could not obtain an ID token. Verify Firebase Web Client ID and SHA-1 ($sha1)."
                }
                return@rememberLauncherForActivityResult
            }
            val displayName = account?.displayName ?: email.substringBefore("@").ifBlank { "Google User" }
            val photoUrl = account?.photoUrl?.toString() ?: ""

            viewModel.handleGoogleSignInSuccess(
                email = email,
                name = displayName,
                idToken = idToken,
                photoUrl = photoUrl,
                onSuccess = {
                    isLoading = false
                    onLoginSuccess()
                },
                onError = { err ->
                    isLoading = false
                    errorDialogText = err
                }
            )
        } catch (e: Throwable) {
            android.util.Log.e("LoginScreen", "Google Sign-In General Error: ${e.message}", e)
            isLoading = false
            errorDialogText = "Google Sign-In failed: ${e.localizedMessage ?: "Please try again."}"
        }
    }

    fun launchLegacyGoogleSignIn(fromFallback: Boolean = false) {
        val activity = context.findActivity()
        try {
            isLoading = true
            launchedFallbackFromCredentialManager = fromFallback
            val lastSignedIn = GoogleSignIn.getLastSignedInAccount(context)
            if (lastSignedIn != null) {
                googleSignInClient.signOut().addOnCompleteListener {
                    try {
                        googleSignInLauncher.launch(googleSignInClient.signInIntent)
                    } catch (e: Throwable) {
                        android.util.Log.e("LoginScreen", "Google Sign-In launch failed: ${e.message}", e)
                        launchedFallbackFromCredentialManager = false
                        if (activity != null) {
                            launchWebGoogleSignIn(activity)
                        } else {
                            isLoading = false
                            errorDialogText = "Google Sign-In error: ${e.localizedMessage ?: "Please try again."}"
                        }
                    }
                }
            } else {
                googleSignInLauncher.launch(googleSignInClient.signInIntent)
            }
        } catch (e: Throwable) {
            android.util.Log.e("LoginScreen", "Google Sign-In signOut/launch failed: ${e.message}", e)
            launchedFallbackFromCredentialManager = false
            if (activity != null) {
                launchWebGoogleSignIn(activity)
            } else {
                isLoading = false
                errorDialogText = "Google Sign-In error: ${e.localizedMessage ?: "Please try again."}"
            }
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
        // Subtle curved wave pattern
        Canvas(modifier = Modifier.fillMaxSize()) {
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(0f, size.height * 0.1f)
                quadraticBezierTo(size.width * 0.25f, size.height * 0.05f, size.width * 0.5f, size.height * 0.1f)
                quadraticBezierTo(size.width * 0.75f, size.height * 0.15f, size.width, size.height * 0.1f)
                lineTo(size.width, 0f)
                lineTo(0f, 0f)
                close()
            }
            drawPath(path, Color(0xFFE5E7E2).copy(alpha = 0.6f))

            val bottomPath = androidx.compose.ui.graphics.Path().apply {
                moveTo(0f, size.height * 0.9f)
                quadraticBezierTo(size.width * 0.5f, size.height * 0.85f, size.width, size.height * 0.9f)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(bottomPath, Color(0xFFE5E7E2).copy(alpha = 0.6f))
        }


        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(top = 24.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically)
        ) {
            
            // 1. HEADER: Logo, Camera Icon, and Tagline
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
                        .testTag("login_app_logo"),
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

                // Brand text
                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "You",
                        color = Color(0xFF0F2C59), // Navy
                        fontSize = 44.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.SansSerif
                    )
                    Text(
                        text = "Snap",
                        color = Color(0xFFFF9F1C), // Gold Orange
                        fontSize = 44.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.SansSerif
                    )
                }

                // Tagline
                Text(
                    text = "Video Sharing Platform",
                    color = Color(0xFF495057), // Dark Gray
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.5.sp
                )
            }

            // 2. MAIN LOGIN CARD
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
                    // Card Title & Subtitle
                    Text(
                        text = "Welcome Back!",
                        color = Color(0xFF0F2C59), // Bold Blue Color
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    
                    Text(
                        text = "Log in to continue your journey with YouSnap",
                        color = Color(0xFF64748B), // Gray Color
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    // Field 1: Username (Outlined Box, completely rounded corners)
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        placeholder = { Text("Username", color = Color(0xFF888888), fontSize = 13.sp) },
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, color = Color(0xFF1E293B)),
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Person,
                                contentDescription = null,
                                tint = Color(0xFF0F2C59), // Dark Blue/Navy Icon
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(50), // Completely Rounded Corners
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
                            .testTag("login_username_input")
                    )

                    // Field 2: Password (Outlined Box, completely rounded corners)
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        placeholder = { Text("Password", color = Color(0xFF888888), fontSize = 13.sp) },
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, color = Color(0xFF1E293B)),
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = Color(0xFF0F2C59), // Dark Blue/Navy Icon
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        trailingIcon = {
                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                Icon(
                                    imageVector = if (passwordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                    contentDescription = "Toggle password visibility",
                                    tint = Color(0xFF0F2C59), // Dark Blue/Navy Icon
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        },
                        singleLine = true,
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        shape = RoundedCornerShape(50), // Completely Rounded Corners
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
                            .testTag("login_password_input")
                    )

                    // Left-aligned Text Link: 'Forgot Password?'
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Text(
                            text = "Forgot Password?",
                            color = Color(0xFF0D47A1), // Blue Color
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .padding(start = 12.dp)
                                .clickable {
                                    viewModel.navigateTo(Screen.ForgotPassword)
                                }
                                .testTag("login_forgot_password_button")
                        )
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    // Login Button with Orange Gradient & "Login →"
                    Button(
                        onClick = {
                            val enteredUsername = username.trim()
                            val enteredPassword = password.trim()

                            if (enteredUsername.isEmpty() || enteredPassword.isEmpty()) {
                                errorDialogText = "Please fill in all fields!"
                            } else {
                                isLoading = true
                                viewModel.loginWithFirebase(
                                    usernameOrEmail = enteredUsername,
                                    pass = enteredPassword,
                                    onSuccess = {
                                        isLoading = false
                                        onLoginSuccess()
                                    },
                                    onError = { error ->
                                        isLoading = false
                                        errorDialogText = error
                                    }
                                )
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                        contentPadding = PaddingValues(),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .shadow(4.dp, RoundedCornerShape(50))
                            .testTag("login_submit_button")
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
                            Text(
                                text = "Login →",
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    // Divider: OR
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        HorizontalDivider(
                            modifier = Modifier.weight(1f),
                            color = Color.LightGray.copy(alpha = 0.5f)
                        )
                        Text(
                            text = "OR",
                            color = Color.Gray,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                        HorizontalDivider(
                            modifier = Modifier.weight(1f),
                            color = Color.LightGray.copy(alpha = 0.5f)
                        )
                    }

                    // Social Button: Google (Outlined, Multi-color G logo, Continue with Google)
                    Button(
                        onClick = {
                            if (isLoading) return@Button
                            val activity = context.findActivity()
                            if (activity == null) {
                                errorDialogText = "Unable to launch Google Sign-In without an Activity context."
                                return@Button
                            }
                            val gmsStatus = try {
                                GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)
                            } catch (_: Throwable) {
                                ConnectionResult.SUCCESS
                            }
                            if (gmsStatus == ConnectionResult.SERVICE_MISSING ||
                                gmsStatus == ConnectionResult.SERVICE_DISABLED ||
                                gmsStatus == ConnectionResult.SERVICE_INVALID
                            ) {
                                launchWebGoogleSignIn(activity)
                                return@Button
                            }

                            isLoading = true
                            coroutineScope.launch {
                                try {
                                    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = webClientId).build()
                                    val request = GetCredentialRequest.Builder()
                                        .addCredentialOption(signInOption)
                                        .build()
                                    val credential = credentialManager.getCredential(activity, request).credential
                                    if (credential is CustomCredential &&
                                        credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
                                    ) {
                                        val googleCred = GoogleIdTokenCredential.createFrom(credential.data)
                                        val idToken = googleCred.idToken
                                        val email = googleCred.id.trim()
                                        val displayName = googleCred.displayName
                                            ?.takeIf { it.isNotBlank() }
                                            ?: email.substringBefore("@").ifBlank { "Google User" }
                                        val photoUrl = googleCred.profilePictureUri?.toString() ?: ""
                                        if (idToken.isBlank()) {
                                            launchLegacyGoogleSignIn(fromFallback = true)
                                        } else {
                                            viewModel.handleGoogleSignInSuccess(
                                                email = email,
                                                name = displayName,
                                                idToken = idToken,
                                                photoUrl = photoUrl,
                                                onSuccess = {
                                                    isLoading = false
                                                    onLoginSuccess()
                                                },
                                                onError = { err ->
                                                    isLoading = false
                                                    errorDialogText = err
                                                }
                                            )
                                        }
                                    } else {
                                        android.util.Log.w("LoginScreen", "Unexpected credential type: ${credential.type}, falling back to legacy GoogleSignIn")
                                        launchLegacyGoogleSignIn(fromFallback = true)
                                    }
                                } catch (e: GetCredentialCancellationException) {
                                    android.util.Log.w(
                                        "LoginScreen",
                                        "CredentialManager cancelled/failed (${e.message}); falling back to backup GoogleSignIn",
                                        e
                                    )
                                    launchLegacyGoogleSignIn(fromFallback = true)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: GetCredentialException) {
                                    android.util.Log.w("LoginScreen", "CredentialManager GetCredentialException (${e.type}): ${e.message}, falling back to legacy GoogleSignIn", e)
                                    launchLegacyGoogleSignIn(fromFallback = true)
                                } catch (e: Exception) {
                                    android.util.Log.w("LoginScreen", "CredentialManager Sign-In error: ${e.message}, falling back to legacy GoogleSignIn", e)
                                    launchLegacyGoogleSignIn(fromFallback = true)
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White),
                        shape = RoundedCornerShape(50),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE0E0E0)), // Light Gray border
                        elevation = ButtonDefaults.buttonElevation(defaultElevation = 2.dp),
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .testTag("login_google_button")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Start,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Spacer(modifier = Modifier.width(4.dp))
                            // Perfect Canvas drawn customized Google colorful 'G'
                            Canvas(modifier = Modifier.size(24.dp)) {
                                val strokeWidthValue = 3.8f.dp.toPx()
                                val centerOffset = Offset(size.width / 2, size.height / 2)

                                // 1. Red top segment
                                drawArc(
                                    color = Color(0xFFEA4335),
                                    startAngle = 220f,
                                    sweepAngle = 100f,
                                    useCenter = false,
                                    topLeft = Offset(strokeWidthValue / 2, strokeWidthValue / 2),
                                    size = Size(size.width - strokeWidthValue, size.height - strokeWidthValue),
                                    style = Stroke(width = strokeWidthValue, cap = StrokeCap.Butt)
                                )
                                // 2. Yellow left segment
                                drawArc(
                                    color = Color(0xFFFBBC05),
                                    startAngle = 140f,
                                    sweepAngle = 80f,
                                    useCenter = false,
                                    topLeft = Offset(strokeWidthValue / 2, strokeWidthValue / 2),
                                    size = Size(size.width - strokeWidthValue, size.height - strokeWidthValue),
                                    style = Stroke(width = strokeWidthValue, cap = StrokeCap.Butt)
                                )
                                // 3. Green bottom segment
                                drawArc(
                                    color = Color(0xFF34A853),
                                    startAngle = 40f,
                                    sweepAngle = 100f,
                                    useCenter = false,
                                    topLeft = Offset(strokeWidthValue / 2, strokeWidthValue / 2),
                                    size = Size(size.width - strokeWidthValue, size.height - strokeWidthValue),
                                    style = Stroke(width = strokeWidthValue, cap = StrokeCap.Butt)
                                )
                                // 4. Blue right segment & inner bar
                                drawArc(
                                    color = Color(0xFF4285F4),
                                    startAngle = -40f,
                                    sweepAngle = 80f,
                                    useCenter = false,
                                    topLeft = Offset(strokeWidthValue / 2, strokeWidthValue / 2),
                                    size = Size(size.width - strokeWidthValue, size.height - strokeWidthValue),
                                    style = Stroke(width = strokeWidthValue, cap = StrokeCap.Butt)
                                )

                                // Inner horizontal bar of G
                                drawLine(
                                    color = Color(0xFF4285F4),
                                    start = Offset(centerOffset.x - 1.dp.toPx(), centerOffset.y),
                                    end = Offset(size.width - strokeWidthValue / 2, size.height / 2),
                                    strokeWidth = strokeWidthValue
                                )
                            }
                            Spacer(modifier = Modifier.width(16.dp))
                            Text(
                                text = "Continue with Google",
                                color = Color(0xFF1E293B), // Dark Charcoal
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    // Skip & Demo Login options removed as requested
                }
            }
        }

        // Render loading overlay if isLoading is true
        if (isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.4f))
                    .clickable(enabled = false) {},
                contentAlignment = Alignment.Center
            ) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        CircularProgressIndicator(color = Color(0xFF0F2C59))
                        Text(
                            text = "Logging in...",
                            color = Color(0xFF0F2C59),
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }
                }
            }
        }

        // Browser Google Sign-In fallback prompt if Play Services aborted
        if (browserFallbackPromptText != null) {
            AlertDialog(
                onDismissRequest = { browserFallbackPromptText = null },
                title = { Text("Continue with Google", fontWeight = FontWeight.Bold, color = Color(0xFF0F2C59)) },
                text = { Text(browserFallbackPromptText ?: "", fontSize = 14.sp) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val activity = context.findActivity()
                            browserFallbackPromptText = null
                            if (activity != null) {
                                launchWebGoogleSignIn(activity)
                            } else {
                                errorDialogText = "Unable to launch browser Google Sign-In without an Activity context."
                            }
                        }
                    ) {
                        Text("Continue via Browser", fontWeight = FontWeight.Bold, color = Color(0xFF0F2C59))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { browserFallbackPromptText = null }) {
                        Text("Cancel", color = Color(0xFF64748B))
                    }
                },
                shape = RoundedCornerShape(16.dp),
                containerColor = Color.White
            )
        }

        // Render premium custom validation error alert dialog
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
    }
}
