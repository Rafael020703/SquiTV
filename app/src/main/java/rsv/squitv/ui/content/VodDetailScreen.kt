package rsv.squitv.ui.content

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import coil.compose.AsyncImage
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import rsv.squitv.R
import rsv.squitv.core.ui.components.badges.AgeBadge
import rsv.squitv.core.ui.components.badges.GenreBadge
import rsv.squitv.core.ui.components.badges.RatingBadge
import rsv.squitv.core.ui.components.buttons.AppButton
import rsv.squitv.core.ui.components.buttons.AppIconButton
import rsv.squitv.core.ui.components.buttons.AppSecondaryButton
import rsv.squitv.core.ui.components.navigation.AppHeader
import rsv.squitv.core.ui.components.content.ActorAvatar
import rsv.squitv.core.ui.components.content.MetadataItem
import rsv.squitv.core.ui.theme.AppDesignSystem
import rsv.squitv.core.ui.theme.AppDimensions
import rsv.squitv.domain.model.ContentType
import rsv.squitv.domain.model.IptvItem
import rsv.squitv.ui.dashboard.*
import rsv.squitv.ui.viewmodel.MainViewModel
import rsv.squitv.ui.viewmodel.library.LibraryViewModel
import androidx.hilt.navigation.compose.hiltViewModel
import rsv.squitv.util.rememberWindowInfo
import androidx.core.net.toUri
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import coil.request.ImageRequest
import coil.size.Precision
import rsv.squitv.data.model.VodDetails
import rsv.squitv.data.model.XtreamVodInfo
import rsv.squitv.util.WindowInfo
import kotlinx.coroutines.CancellationException

@OptIn(ExperimentalMaterial3Api::class)
@UnstableApi
@Composable
fun VodDetailScreen(
    vodId: Int,
    vodName: String,
    icon: String?,
    viewModel: MainViewModel,
    libraryViewModel: LibraryViewModel = hiltViewModel(),
    onBack: () -> Unit,
    onPlay: (Int, String, String?) -> Unit,
    onActorClick: (String) -> Unit,
    onGenreClick: (String) -> Unit = {},
    onDirectorClick: (String) -> Unit = {},
    onSimilarClick: (IptvItem) -> Unit = {},
    initialContainer: String? = null,
) {
    val context = LocalContext.current
    val favorites by libraryViewModel.favorites.collectAsState()
    val credentials = viewModel.credentials
    var vodInfo by remember(vodId, credentials) { mutableStateOf<XtreamVodInfo?>(null) }
    var isLoading by remember(vodId, credentials) { mutableStateOf(credentials != null) }

    val isFavorite = remember(favorites, vodId) { 
        favorites.any { it.id == vodId.toString() && (it.type == ContentType.MOVIE) } 
    }

    LaunchedEffect(vodId, credentials) {
        if (credentials != null) {
            isLoading = true
            try {
                vodInfo = libraryViewModel.getVodInfo(credentials, vodId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {}
            finally { isLoading = false }
        }
    }

    var similarContent by remember(vodId, credentials) { mutableStateOf(emptyList<IptvItem>()) }
    LaunchedEffect(vodId, credentials, isLoading) {
        if (credentials != null && !isLoading) similarContent = libraryViewModel.getSimilarContent(vodId, ContentType.MOVIE)
    }
    val watchProgress by libraryViewModel.watchProgress.collectAsStateWithLifecycle()
    val currentProgress = watchProgress[vodId]
    
    val windowInfo = rememberWindowInfo()
    val playButtonFocusRequester = remember { FocusRequester() }

    val canPlay = !isLoading || !initialContainer.isNullOrBlank()
    LaunchedEffect(vodId, canPlay) {
        if (canPlay) {
            withFrameNanos {}
            try { playButtonFocusRequester.requestFocus() } catch (_: Exception) {}
        }
    }

    PortalBackground {
        VodDetailContent(
            vodId = vodId,
            vodName = vodName,
            icon = icon,
            vodInfo = vodInfo,
            isLoading = isLoading,
            isFavorite = isFavorite,
            currentProgress = currentProgress,
            onBack = onBack,
            onPlay = onPlay,
            onActorClick = onActorClick,
            onGenreClick = onGenreClick,
            onDirectorClick = onDirectorClick,
            onToggleFavorite = {
                val item = IptvItem(
                    id = vodId.toString(),
                    name = vodName,
                    icon = icon,
                    type = ContentType.MOVIE,
                    rating = vodInfo?.info?.rating,
                    releaseDate = vodInfo?.info?.releaseDate,
                    containerExtension = vodInfo?.movieData?.container_extension
                )
                libraryViewModel.toggleFavorite(item, !isFavorite)
            },
            onDownload = {
                val item = IptvItem(
                    id = vodId.toString(),
                    name = vodName,
                    icon = icon,
                    type = ContentType.MOVIE,
                    containerExtension = vodInfo?.movieData?.container_extension ?: initialContainer ?: "mp4"
                )
                libraryViewModel.startDownload(item)
            },
            similarContent = similarContent,
            onSimilarClick = onSimilarClick,
            initialContainer = initialContainer,
            watchProgress = watchProgress,
            windowInfo = windowInfo,
            playButtonFocusRequester = playButtonFocusRequester,
            onViewTrailer = { trailerId ->
                try {
                    val intent = Intent(Intent.ACTION_VIEW, "https://www.youtube.com/watch?v=$trailerId".toUri())
                    context.startActivity(intent)
                } catch (_: Exception) {}
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@UnstableApi
@Composable
fun VodDetailContent(
    vodId: Int,
    vodName: String,
    icon: String?,
    vodInfo: XtreamVodInfo?,
    isLoading: Boolean,
    isFavorite: Boolean,
    currentProgress: Float?,
    onBack: () -> Unit,
    onPlay: (Int, String, String?) -> Unit,
    onActorClick: (String) -> Unit,
    onGenreClick: (String) -> Unit,
    onDirectorClick: (String) -> Unit,
    onToggleFavorite: () -> Unit,
    onDownload: () -> Unit,
    similarContent: List<IptvItem>,
    watchProgress: Map<Int, Float>,
    windowInfo: WindowInfo,
    playButtonFocusRequester: FocusRequester,
    onViewTrailer: (String) -> Unit,
    onSimilarClick: (IptvItem) -> Unit = {},
    initialContainer: String? = null,
) {
    val tokens = AppDesignSystem
    val isTv = windowInfo.isTv
    val backdropUrl = rsv.squitv.core.ui.components.content.ContentImageSource(
        vodInfo?.info?.backdropPath.orEmpty() + listOf(vodInfo?.info?.movieImage, icon))
    val density = LocalDensity.current

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val compact = maxWidth < 700.dp
        var showFullPlot by remember(vodId) { mutableStateOf(false) }
        var plotOverflows by remember(vodId, vodInfo?.info?.plot) { mutableStateOf(false) }
        val screenWidthPx = with(density) { maxWidth.toPx() }.toInt()
        val screenHeightPx = with(density) { maxHeight.toPx() }.toInt()

        AsyncImage(
            model = ImageRequest.Builder(LocalContext.current)
                .data(backdropUrl)
                .size(screenWidthPx, screenHeightPx)
                .precision(Precision.INEXACT)
                .crossfade(true)
                .build(),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
            alpha = 0.3f
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, tokens.colors.background.copy(alpha = 0.8f), tokens.colors.background)
                    )
                )
        )

        run {
            val movie = vodInfo?.info

            Column(modifier = Modifier.fillMaxSize()) {
                AppHeader(
                    title = "",
                    actions = {
                        AppIconButton(
                            icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            onClick = onToggleFavorite,
                            tint = if (isFavorite) tokens.colors.error else tokens.colors.textPrimary
                        )
                    }
                )

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = tokens.spacing.large, vertical = tokens.spacing.medium),
                    verticalArrangement = Arrangement.spacedBy(tokens.spacing.large)
                ) {
                Row(horizontalArrangement = Arrangement.spacedBy(if (compact) 16.dp else 28.dp)) {
                    if (!compact) Surface(
                        shape = tokens.shapes.extraLarge,
                        shadowElevation = 24.dp,
                        modifier = Modifier
                            .width(184.dp)
                            .aspectRatio(AppDimensions.posterAspectRatio)
                            .border(
                                tokens.dimensions.standardBorderWidth * 2,
                                Color.White.copy(alpha = 0.1f),
                                tokens.shapes.extraLarge
                            )
                    ) {
                        AsyncImage(
                            model = rsv.squitv.core.ui.components.content.ContentImageSource(listOf(vodInfo?.info?.movieImage, icon)),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.Top
                    ) {
                        val titleStyle = if (isTv) tokens.typography.headline else tokens.typography.title
                        
                        Text(
                            text = vodName,
                            style = titleStyle, 
                            fontWeight = FontWeight.Black, 
                            color = tokens.colors.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            letterSpacing = 1.sp
                        )

                        Spacer(modifier = Modifier.height(tokens.spacing.small))

                        FlowRow(
                            verticalArrangement = Arrangement.spacedBy(tokens.spacing.small),
                            horizontalArrangement = Arrangement.spacedBy(tokens.spacing.large), 
                        ) {
                            RatingBadge(movie?.rating ?: "0")
                            movie?.releaseDate?.let { MetadataItem(it) }
                            val age = movie?.age ?: movie?.mpaaRating
                            if (!age.isNullOrBlank()) { AgeBadge(age) }
                            movie?.duration?.let { MetadataItem(it) }
                        }

                        Spacer(modifier = Modifier.height(tokens.spacing.large))

                        // ACTIONS
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
                            verticalArrangement = Arrangement.spacedBy(tokens.spacing.small),
                        ) {
                            val isResuming = currentProgress != null && currentProgress > 0.05f
                            val containerExt = vodInfo?.movieData?.container_extension ?: initialContainer ?: "mp4"
                            AppButton(
                                text = if (isResuming) stringResource(R.string.row_continue_watching) else stringResource(R.string.watch_now_button),
                                icon = if (isResuming) Icons.Rounded.History else Icons.Rounded.PlayArrow,
                                onClick = { onPlay(vodId, vodName, containerExt) },
                                enabled = !isLoading || !initialContainer.isNullOrBlank(),
                                modifier = Modifier
                                    .height(if (isTv) 56.dp else 48.dp)
                                    .focusRequester(playButtonFocusRequester)
                            )
                            
                            if (!movie?.youtubeTrailer.isNullOrBlank()) {
                                AppSecondaryButton(
                                    text = "TRAILER",
                                    icon = Icons.Rounded.PlayCircle,
                                    onClick = { onViewTrailer(movie.youtubeTrailer!!) },
                                    modifier = Modifier.height(if (isTv) 56.dp else 48.dp)
                                )
                            }

                            if (!isLoading || !initialContainer.isNullOrBlank()) AppIconButton(
                                icon = Icons.Rounded.Download,
                                onClick = onDownload,
                                modifier = Modifier.size(if (isTv) 56.dp else 48.dp)
                            )
                        }

                        if (currentProgress != null) {
                            Spacer(modifier = Modifier.height(tokens.spacing.medium))
                            LinearProgressIndicator(
                                progress = { currentProgress },
                                modifier = Modifier.fillMaxWidth().height(tokens.spacing.micro).clip(CircleShape),
                                color = tokens.colors.primary,
                                trackColor = Color.White.copy(alpha = 0.1f)
                            )
                        }

                        Spacer(modifier = Modifier.height(tokens.spacing.large))

                        if (isLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else Text(
                            text = movie?.plot ?: stringResource(R.string.no_description),
                            style = tokens.typography.body.copy(fontSize = 13.sp, lineHeight = 18.sp),
                            color = tokens.colors.textSecondary,
                            maxLines = if (showFullPlot) Int.MAX_VALUE else 4,
                            overflow = TextOverflow.Ellipsis,
                            onTextLayout = { if (!showFullPlot) plotOverflows = it.hasVisualOverflow },
                        )
                        if (plotOverflows || showFullPlot) TextButton(onClick = { showFullPlot = !showFullPlot }) {
                            Text(stringResource(if (showFullPlot) R.string.details_read_less else R.string.details_read_more))
                        }

                        if (!movie?.director.isNullOrBlank() || !movie?.genre.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(tokens.spacing.small))
                            Text(
                                text = buildString {
                                    if (!movie?.director.isNullOrBlank()) append("Diretor: ${movie.director}  ")
                                    if (!movie?.genre.isNullOrBlank()) append("Gênero: ${movie.genre}")
                                },
                                style = tokens.typography.caption.copy(fontSize = 11.sp),
                                color = tokens.colors.textSecondary.copy(alpha = 0.8f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (similarContent.isNotEmpty()) {
                    ContentRow(title = stringResource(R.string.details_similar), items = similarContent,
                        watchProgress = watchProgress, onItemClick = onSimilarClick)
                }
                }
            }
        }
    }
}

@Composable
fun MetadataDetailsSection(
    movie: VodDetails?,
    onGenreClick: (String) -> Unit,
    onDirectorClick: (String) -> Unit
) {
    val tokens = AppDesignSystem
    Column(modifier = Modifier.padding(vertical = tokens.spacing.medium)) {
        if (!movie?.director.isNullOrBlank()) {
            Text(
                text = stringResource(R.string.director_label).uppercase(),
                style = tokens.typography.caption,
                color = tokens.colors.primary,
                fontWeight = FontWeight.Black
            )
            Text(
                text = movie.director!!, 
                color = tokens.colors.textPrimary, 
                style = tokens.typography.title, 
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(tokens.shapes.small)
                    .clickable { onDirectorClick(movie.director!!) }
                    .padding(vertical = tokens.spacing.tiny)
            )
        }
        if (!movie?.genre.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(tokens.spacing.large))
            Text(
                text = stringResource(R.string.genre_label).uppercase(),
                style = tokens.typography.caption,
                color = tokens.colors.primary,
                fontWeight = FontWeight.Black
            )
            val genres = remember(movie.genre) { movie.genre!!.split(",").map { it.trim() } }
            Row(
                modifier = Modifier.padding(top = tokens.spacing.medium),
                horizontalArrangement = Arrangement.spacedBy(tokens.spacing.small)
            ) {
                genres.forEach { genre ->
                    GenreBadge(genre, onClick = { onGenreClick(genre) })
                }
            }
        }
    }
}
