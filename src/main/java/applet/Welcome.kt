package applet

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

// The first page after installing: read right away, or sign in first.

/** Lies over the first list, which loads meanwhile, and lifts away once the person has chosen. */
@Composable
internal fun FirstOpen(reader: Reader) {
    // Someone who is signed in already has nothing to choose.
    LaunchedEffect(reader.account) { if (reader.account.isNotEmpty()) reader.welcomed() }
    AnimatedVisibility(reader.welcoming, enter = EnterTransition.None,
        exit = fadeOut(Motion.pageOut()) + slideOutVertically(Motion.pageOut()) { -it / 12 }) { Leaving(reader.welcoming) { Welcome(reader) } }
}

@Composable
internal fun Welcome(reader: Reader) = Column(Modifier.fillMaxSize().background(page)) {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Picture(Art.STRATA, "signin-Hacker News", Modifier.fillMaxWidth().height(330.dp))
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).padding(start = 20.dp, end = 20.dp, top = 23.dp, bottom = 26.dp)) {
            Eyebrow("Moksha · news.ycombinator.com")
            BasicText(buildAnnotatedString {
                append("Hacker News,\n")
                withStyle(SpanStyle(accent)) { append("easier on the thumbs.") }
            }, Modifier.padding(top = 6.dp, bottom = 10.dp).semantics { heading() },
                style = TextStyle(ink, 32.sp, FontWeight.Bold, fontFamily = Rounded, lineHeight = 1.06.em, letterSpacing = (-.02).em))
            Label("Read without an account. Sign in to vote, comment, submit and see your replies.", 15f, height = 1.45f)
        }
    }
    Foot(Modifier.background(card).navigationBarsPadding()) {
        Action("Sign in on news.ycombinator.com", Modifier.fillMaxWidth(), Tone.MAIN) { reader.signIn() }
        Spacer(Modifier.height(10.dp))
        Action("Read without signing in", Modifier.fillMaxWidth()) { reader.welcomed() }
    }
}
