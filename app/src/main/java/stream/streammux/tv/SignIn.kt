package stream.streammux.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.screens.account.AccountUiState
import com.nuvio.tv.ui.screens.account.AccountViewModel
import com.nuvio.tv.ui.screens.account.InputField
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private val Canvas = Color(0xFF000000)
private val Surface = Color(0xFF0A0A0D)
private val Line = Color(0xFF24242A)
private val TextMain = Color(0xFFF4F4F6)
private val TextMuted = Color(0xFF8B8B97)
private val Accent = Color(0xFF7867FF)
private val Danger = Color(0xFFFF6B72)

/** The first rows need the account's catalogs; past this, Home opens and fills in by itself. */
private const val CATALOGS_WAIT_MS = 12_000L

/**
 * StreamMux works with an account, so nothing else opens before one is signed in.
 * True while this drew the screen: the caller stops there.
 */
@Composable
fun signInGate(authState: AuthState, firstLaunch: Boolean, hasCatalogs: Boolean, onSignedIn: suspend () -> Unit): Boolean {
    if (!BuildConfig.STREAMMUX) return false
    var entering by remember { mutableStateOf(false) }
    val catalogs by rememberUpdatedState(hasCatalogs)
    when (authState) {
        is AuthState.SignedOut -> {
            entering = true
            SignInScreen()
            return true
        }
        is AuthState.FullAccount -> {
            if (!entering) return false
            LaunchedEffect(authState.userId) {
                onSignedIn()
                withTimeoutOrNull(CATALOGS_WAIT_MS) { snapshotFlow { catalogs }.first { it } }
                entering = false
            }
            Preparing(stringResource(R.string.smx_signin_preparing))
            return true
        }
        else -> {
            // Offline with a kept session also reads as loading: whoever signed in before gets in.
            if (!firstLaunch && !entering) return false
            Preparing(null)
            return true
        }
    }
}

@Composable
private fun Preparing(text: String?) {
    Column(
        Modifier.fillMaxSize().background(Canvas),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Wordmark(Modifier.height(56.dp))
        Spacer(Modifier.height(32.dp))
        LoadingIndicator(Modifier.size(36.dp), color = Accent)
        if (text != null) {
            Spacer(Modifier.height(20.dp))
            Text(text, color = TextMuted, fontSize = 16.sp)
        }
    }
}

@Composable
private fun Wordmark(modifier: Modifier) =
    Image(painterResource(R.drawable.app_logo_wordmark), contentDescription = "StreamMux", modifier = modifier)

@Composable
private fun SignInScreen(viewModel: AccountViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsState()
    var withPassword by rememberSaveable { mutableStateOf(false) }
    val approved = state.qrLoginStatus?.contains("approved", ignoreCase = true) == true

    DisposableEffect(Unit) { onDispose { viewModel.clearQrLoginSession() } }
    BackHandler(enabled = withPassword) { withPassword = false }
    LaunchedEffect(withPassword, state.qrLoginCode, state.isLoading, state.error) {
        if (!withPassword && state.qrLoginCode.isNullOrBlank() && state.error.isNullOrBlank() && !state.isLoading) {
            viewModel.startQrLogin()
        }
    }
    LaunchedEffect(approved, state.isLoading) {
        if (approved && !state.isLoading) viewModel.exchangeQrLogin()
    }

    Row(Modifier.fillMaxSize().background(Canvas).technicalGrid()) {
        Column(
            Modifier.weight(1f).fillMaxHeight().padding(horizontal = 56.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Wordmark(Modifier.height(52.dp))
            Spacer(Modifier.height(36.dp))
            Text(
                stringResource(R.string.smx_signin_title), color = TextMain,
                style = TextStyle(fontSize = 40.sp, lineHeight = 45.sp, fontWeight = FontWeight.Black, letterSpacing = (-1).sp)
            )
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.smx_signin_body), color = TextMuted, fontSize = 17.sp, lineHeight = 26.sp)
        }
        Column(
            Modifier.width(440.dp).fillMaxHeight().background(Surface).border(1.dp, Line).padding(horizontal = 44.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            if (withPassword) {
                PasswordForm(state, viewModel::signIn, onQr = { withPassword = false })
            } else {
                QrPane(state, onRetry = viewModel::startQrLogin, onPassword = {
                    viewModel.clearQrLoginSession()
                    withPassword = true
                })
            }
        }
    }
}

@Composable
private fun QrPane(state: AccountUiState, onRetry: () -> Unit, onPassword: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocusAfterFrames(frames = 3) }
    val bitmap = remember(state.qrLoginBitmap) { state.qrLoginBitmap?.asImageBitmap() }
    val failed = !state.error.isNullOrBlank()

    Text(stringResource(R.string.smx_signin_scan), color = TextMain, fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    Spacer(Modifier.height(20.dp))
    Box(
        Modifier.size(208.dp).background(if (bitmap != null) Color.White else Canvas, RoundedCornerShape(5.dp))
            .border(1.dp, Line, RoundedCornerShape(5.dp)).padding(8.dp),
        contentAlignment = Alignment.Center
    ) {
        when {
            bitmap != null -> Image(bitmap, contentDescription = stringResource(R.string.smx_signin_scan), modifier = Modifier.fillMaxSize(), filterQuality = FilterQuality.None)
            failed -> Text(stringResource(R.string.smx_signin_unavailable), color = TextMuted, fontSize = 14.sp, textAlign = TextAlign.Center)
            else -> LoadingIndicator(Modifier.size(32.dp), color = Accent)
        }
    }
    Spacer(Modifier.height(18.dp))
    (state.qrLoginUserCode ?: state.qrLoginCode)?.let { code ->
        Text(
            stringResource(R.string.smx_signin_or_open, BuildConfig.STREAMMUX_LINK_URL.substringAfter("://")),
            color = TextMuted, fontSize = 14.sp, textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(6.dp))
        Text(code, color = TextMain, style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp))
    }
    if (failed) Notice(state.error.orEmpty())
    Spacer(Modifier.height(24.dp))
    if (failed) {
        Action(stringResource(R.string.smx_signin_retry), onRetry, Modifier.focusRequester(focus), primary = true)
        Spacer(Modifier.height(10.dp))
    }
    Action(stringResource(R.string.smx_signin_with_password), onPassword, if (failed) Modifier else Modifier.focusRequester(focus))
}

@Composable
private fun PasswordForm(state: AccountUiState, onSignIn: (String, String) -> Unit, onQr: () -> Unit) {
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocusAfterFrames(frames = 3) }
    val ready = email.isNotBlank() && password.isNotBlank() && !state.isLoading
    val submit = { if (ready) onSignIn(email.trim(), password) }

    Text(stringResource(R.string.smx_signin_with_password), color = TextMain, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(24.dp))
    InputField(
        value = email, onValueChange = { email = it }, placeholder = stringResource(R.string.auth_email_placeholder),
        keyboardType = KeyboardType.Email, imeAction = ImeAction.Next, onImeAction = { passwordFocus.requestFocus() },
        modifier = Modifier.arrowsLeaveField().focusRequester(focus)
    )
    Spacer(Modifier.height(12.dp))
    InputField(
        value = password, onValueChange = { password = it }, placeholder = stringResource(R.string.auth_password_placeholder),
        keyboardType = KeyboardType.Password, isPassword = true, imeAction = ImeAction.Done, onImeAction = submit,
        modifier = Modifier.arrowsLeaveField().focusRequester(passwordFocus)
    )
    if (!state.error.isNullOrBlank()) Notice(state.error)
    Spacer(Modifier.height(20.dp))
    Action(stringResource(if (state.isLoading) R.string.auth_email_signing_in else R.string.auth_email_sign_in), submit, primary = true)
    Spacer(Modifier.height(10.dp))
    Action(stringResource(R.string.smx_signin_with_qr), onQr)
}

/** A text field keeps the arrows of some remotes to itself; up and down always change the row here. */
@Composable
private fun Modifier.arrowsLeaveField(): Modifier {
    val focusManager = LocalFocusManager.current
    return onPreviewKeyEvent { event ->
        when {
            event.type != KeyEventType.KeyDown -> false
            event.key == Key.DirectionDown -> focusManager.moveFocus(FocusDirection.Down)
            event.key == Key.DirectionUp -> focusManager.moveFocus(FocusDirection.Up)
            else -> false
        }
    }
}

@Composable
private fun Notice(text: String) {
    Spacer(Modifier.height(14.dp))
    Text(text, color = Danger, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun Action(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false) {
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = ButtonDefaults.shape(RoundedCornerShape(5.dp)),
        scale = ButtonDefaults.scale(focusedScale = 1.02f),
        colors = ButtonDefaults.colors(
            containerColor = if (primary) TextMain else Line,
            contentColor = if (primary) Canvas else TextMain,
            focusedContainerColor = Accent,
            focusedContentColor = Color.White
        )
    ) {
        Text(text, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold)
    }
}

private fun Modifier.technicalGrid() = drawBehind {
    val step = 48.dp.toPx()
    val color = Line.copy(alpha = .45f)
    var x = step
    while (x < size.width) { drawLine(color, Offset(x, 0f), Offset(x, size.height)); x += step }
    var y = step
    while (y < size.height) { drawLine(color, Offset(0f, y), Offset(size.width, y)); y += step }
}
