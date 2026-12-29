package org.fossify.gallery.activities

import org.fossify.gallery.extensions.deferCleanupWrite
import android.app.WallpaperManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.os.AsyncTask
import android.os.Bundle
import android.os.Handler
import android.os.SystemClock
import android.view.ViewGroup
import android.widget.RelativeLayout
import androidx.core.net.toUri
import androidx.core.view.doOnDetach
import androidx.core.view.doOnPreDraw
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.request.target.SimpleTarget
import com.bumptech.glide.request.transition.Transition
import java.io.File
import java.io.IOException
import org.fossify.commons.dialogs.CreateNewFolderDialog
import org.fossify.commons.dialogs.RadioGroupDialog
import org.fossify.commons.extensions.appLockManager
import org.fossify.commons.extensions.areSystemAnimationsEnabled
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.deleteFiles
import org.fossify.commons.extensions.getFilenameFromPath
import org.fossify.commons.extensions.getIsPathDirectory
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.getTimeFormat
import org.fossify.commons.extensions.handleHiddenFolderPasswordProtection
import org.fossify.commons.extensions.handleLockedFolderOpening
import org.fossify.commons.extensions.hideKeyboard
import org.fossify.commons.extensions.isExternalStorageManager
import org.fossify.commons.extensions.isGone
import org.fossify.commons.extensions.isMediaFile
import org.fossify.commons.extensions.isVideoFast
import org.fossify.commons.extensions.isVisible
import org.fossify.commons.extensions.recycleBinPath
import org.fossify.commons.extensions.showErrorToast
import org.fossify.commons.extensions.toast
import org.fossify.commons.extensions.viewBinding
import org.fossify.commons.helpers.FAVORITES
import org.fossify.commons.helpers.IS_FROM_GALLERY
import org.fossify.commons.helpers.REQUEST_EDIT_IMAGE
import org.fossify.commons.helpers.SORT_BY_RANDOM
import org.fossify.commons.helpers.VIEW_TYPE_GRID
import org.fossify.commons.helpers.VIEW_TYPE_LIST
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.helpers.isRPlus
import org.fossify.commons.models.FileDirItem
import org.fossify.commons.models.RadioItem
import org.fossify.commons.views.MyGridLayoutManager
import org.fossify.commons.views.MyRecyclerView
import org.fossify.gallery.R
import org.fossify.gallery.adapters.MediaAdapter
import org.fossify.gallery.asynctasks.GetMediaAsynctask
import org.fossify.gallery.databinding.ActivityMediaBinding
import org.fossify.gallery.dialogs.ChangeGroupingDialog
import org.fossify.gallery.dialogs.ChangeSortingDialog
import org.fossify.gallery.dialogs.ChangeViewTypeDialog
import org.fossify.gallery.dialogs.FilterMediaDialog
import org.fossify.gallery.dialogs.GrantAllFilesDialog
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extensions.deleteDBPath
import org.fossify.gallery.extensions.directoryDB
import org.fossify.gallery.extensions.emptyAndDisableTheRecycleBin
import org.fossify.gallery.extensions.emptyTheRecycleBin
import org.fossify.gallery.extensions.getCachedMedia
import org.fossify.gallery.extensions.getHumanizedFilename
import org.fossify.gallery.extensions.isDownloadsFolder
import org.fossify.gallery.extensions.launchAbout
import org.fossify.gallery.extensions.launchCamera
import org.fossify.gallery.extensions.launchGesturePlayer
import org.fossify.gallery.extensions.launchSettings
import org.fossify.gallery.extensions.mediaDB
import org.fossify.gallery.extensions.movePathsInRecycleBin
import org.fossify.gallery.extensions.openPath
import org.fossify.gallery.extensions.openRecycleBin
import org.fossify.gallery.extensions.pruneMissingMedia
import org.fossify.gallery.extensions.restoreRecycleBinPaths
import org.fossify.gallery.extensions.showRecycleBinEmptyingDialog
import org.fossify.gallery.extensions.showRestoreConfirmationDialog
import org.fossify.gallery.extensions.tryDeleteFileDirItem
import org.fossify.gallery.extensions.updateWidgets
import org.fossify.gallery.helpers.ALBUM_FAVORITES_ONLY
import org.fossify.gallery.helpers.DIRECTORY
import org.fossify.gallery.helpers.GET_ANY_INTENT
import org.fossify.gallery.helpers.GET_IMAGE_INTENT
import org.fossify.gallery.helpers.GET_VIDEO_INTENT
import org.fossify.gallery.helpers.GridSpacingItemDecoration
import org.fossify.gallery.helpers.IS_IN_RECYCLE_BIN
import org.fossify.gallery.helpers.LOCATE_IN_ALBUM
import org.fossify.gallery.helpers.MAX_COLUMN_COUNT
import org.fossify.gallery.helpers.MediaFetcher
import org.fossify.gallery.helpers.PATH
import org.fossify.gallery.helpers.PICKED_PATHS
import org.fossify.gallery.helpers.RECYCLE_BIN
import org.fossify.gallery.helpers.SET_WALLPAPER_INTENT
import org.fossify.gallery.helpers.SHOW_ALL
import org.fossify.gallery.helpers.SHOW_FAVORITES
import org.fossify.gallery.helpers.SHOW_RECYCLE_BIN
import org.fossify.gallery.helpers.SHOW_TEMP_HIDDEN_DURATION
import org.fossify.gallery.helpers.SKIP_AUTHENTICATION
import org.fossify.gallery.helpers.SLIDESHOW_START_ON_ENTER
import org.fossify.gallery.helpers.ThumbnailStats
import org.fossify.gallery.helpers.VIDEO_PLAYER_APP
import org.fossify.gallery.helpers.VIDEO_PLAYER_SYSTEM
import org.fossify.gallery.helpers.ViewerHandoff
import org.fossify.gallery.index.Diagnostics
import org.fossify.gallery.index.gridLoadMinimum
import org.fossify.gallery.index.GridPages
import org.fossify.gallery.index.ScanTrigger
import org.fossify.gallery.index.libraryIndex
import org.fossify.gallery.interfaces.MediaOperationsListener
import org.fossify.gallery.models.Medium
import org.fossify.gallery.models.ThumbnailItem
import org.fossify.gallery.models.ThumbnailSection

class MediaActivity : SimpleActivity(), MediaOperationsListener {
    override var isSearchBarEnabled = true
    

    private var mPath = ""
    private var mIsGetImageIntent = false
    private var mIsGetVideoIntent = false
    private var mIsGetAnyIntent = false
    private var mIsGettingMedia = false
    private var mAllowPickingMultiple = false
    private var mShowAll = false
    private val isAlbum get() = !mShowAll && mPath.isNotEmpty() && mPath != RECYCLE_BIN && mPath != FAVORITES
    private var favoritesOnly = false
    private val openingSourceAlbum get() = intent.hasExtra(LOCATE_IN_ALBUM)
    private var pendingLocation: String? = null
    private var mLoadedInitialPhotos = false
    private var mShowLoadingIndicator = true
    private var mWasFullscreenViewOpen = false
    private var mLastSearchedText = ""
    @Volatile private var mediaRequest = 0L
    private var pages: GridPages? = null
    private var readingPage = false
    private var thumbnailStats: ThumbnailStats? = null
    private var whenComplete: (() -> Unit)? = null
    private var pendingNotification = false
    private var pendingPull = false
    private var mTempShowHiddenHandler = Handler()
    private var mCurrAsyncTask: GetMediaAsynctask? = null
    private var mZoomListener: MyRecyclerView.MyZoomListener? = null

    private var mStoredAnimateGifs = true
    private var mStoredCropThumbnails = true
    private var mStoredScrollHorizontally = true
    private var mStoredShowFileTypes = true
    private var mStoredRoundedCorners = false
    private var mStoredMarkFavoriteItems = true
    private var mStoredTextColor = 0
    private var mStoredPrimaryColor = 0
    private var mStoredThumbnailSpacing = 0

    private val binding by viewBinding(ActivityMediaBinding::inflate)

    private var mMedia = ArrayList<ThumbnailItem>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)

        intent.apply {
            mIsGetImageIntent = getBooleanExtra(GET_IMAGE_INTENT, false)
            mIsGetVideoIntent = getBooleanExtra(GET_VIDEO_INTENT, false)
            mIsGetAnyIntent = getBooleanExtra(GET_ANY_INTENT, false)
            mAllowPickingMultiple = getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)
        }

        binding.mediaRefreshLayout.setOnRefreshListener {
            if (libraryIndex.deferRefresh()) {
                if (!mShowAll) libraryIndex.changed(mPath)
                binding.mediaRefreshLayout.isRefreshing = false
                toast(R.string.cleanup_queued)
                return@setOnRefreshListener
            }
            if (!mShowAll) libraryIndex.changed(mPath)
            getMedia(manual = true)
        }
        try {
            mPath = intent.getStringExtra(DIRECTORY) ?: ""
            pendingLocation = if (savedInstanceState == null) {
                intent.getStringExtra(LOCATE_IN_ALBUM)
            } else {
                savedInstanceState.getString(LOCATE_IN_ALBUM)
            }
        } catch (e: Exception) {
            showErrorToast(e)
            finish()
            return
        }

        binding.mediaGrid.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                thumbnailStats?.scrolling = newState != RecyclerView.SCROLL_STATE_IDLE
                org.fossify.gallery.index.CleanupTasks.browsing(if (newState == RecyclerView.SCROLL_STATE_IDLE) 3 else 18)
            }

            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                loadVisiblePages()
                getMediaAdapter()?.preload(recyclerView, dx, dy)
            }
        })
        binding.mediaGrid.addOnLayoutChangeListener { grid, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (r - l != oldR - oldL || b - t != oldB - oldT) {
                getMediaAdapter()?.clearPreloads()
                grid.post { if (!isDestroyed) getMediaAdapter()?.preload(binding.mediaGrid) }
            }
        }
        storeStateVariables()
        favoritesOnly = isAlbum && config.albumFavoritesOnly(mPath)
        setupOptionsMenu()
        refreshMenuItems()
        setupEdgeToEdge(
            padTopSystem = listOf(binding.mediaMenu),
            padBottomImeAndSystem = listOf(binding.mediaGrid)
        )

        binding.mediaEmptyTextPlaceholder2.setOnClickListener {
            if (favoritesOnly) toggleAlbumFavorites() else showFilterMediaDialog()
        }

        updateWidgets()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(LOCATE_IN_ALBUM, pendingLocation)
    }

    override fun onStart() {
        super.onStart()
        mTempShowHiddenHandler.removeCallbacksAndMessages(null)
    }

    override fun onResume() {
        super.onResume()
        org.fossify.gallery.index.CleanupTasks.browsing(3)
        thumbnailStats = ThumbnailStats().apply {
            scrolling = binding.mediaGrid.scrollState != RecyclerView.SCROLL_STATE_IDLE
            start(window)
        }
        getMediaAdapter()?.stats = thumbnailStats
        updateMenuColors()
        if (mStoredAnimateGifs != config.animateGifs) {
            getMediaAdapter()?.updateAnimateGifs(config.animateGifs)
        }

        if (mStoredCropThumbnails != config.cropThumbnails) {
            getMediaAdapter()?.updateCropThumbnails(config.cropThumbnails)
        }

        if (mStoredScrollHorizontally != config.scrollHorizontally) {
            mLoadedInitialPhotos = false
            binding.mediaGrid.adapter = null
            getMedia()
        }

        if (mStoredShowFileTypes != config.showThumbnailFileTypes) {
            getMediaAdapter()?.updateShowFileTypes(config.showThumbnailFileTypes)
        }

        if (mStoredTextColor != getProperTextColor()) {
            getMediaAdapter()?.updateTextColor(getProperTextColor())
        }

        val primaryColor = getProperPrimaryColor()
        if (mStoredPrimaryColor != primaryColor) {
            getMediaAdapter()?.updatePrimaryColor()
        }

        var restorePosition = RecyclerView.NO_POSITION
        val ratioChanged = getMediaAdapter()?.gridRatio?.let { it != config.mediaThumbnailRatio } == true
        if (
            ratioChanged
            || mStoredThumbnailSpacing != config.thumbnailSpacing
            || mStoredRoundedCorners != config.fileRoundedCorners
            || mStoredMarkFavoriteItems != config.markFavoriteItems
        ) {
            // 更换比例后重新测量再加载，避免 Glide 沿用旧的裁剪尺寸。
            val layout = binding.mediaGrid.layoutManager as GridLayoutManager
            restorePosition = layout.findFirstVisibleItemPosition()
            binding.mediaGrid.adapter = null
            setupAdapter()
            if (restorePosition != RecyclerView.NO_POSITION) layout.scrollToPositionWithOffset(restorePosition, 0)
        }

        refreshMenuItems()

        binding.mediaFastscroller.updateColors(primaryColor)
        binding.mediaRefreshLayout.isEnabled = config.enablePullToRefresh
        getMediaAdapter()?.apply {
            dateFormat = config.dateFormat
            timeFormat = getTimeFormat()
        }

        binding.loadingIndicator.setIndicatorColor(getProperPrimaryColor())
        binding.mediaEmptyTextPlaceholder.setTextColor(getProperTextColor())
        binding.mediaEmptyTextPlaceholder2.setTextColor(getProperPrimaryColor())
        binding.mediaEmptyTextPlaceholder2.bringToFront()

        // do not refresh Random sorted files after opening a fullscreen image and going Back
        val isRandomSorting = config.getFolderSorting(if (mShowAll) SHOW_ALL else mPath) and SORT_BY_RANDOM != 0
        if (favoritesOnly || mMedia.isEmpty() || !isRandomSorting || !mWasFullscreenViewOpen) {
            if (shouldSkipAuthentication()) {
                tryLoadGallery(restorePosition)
            } else {
                handleLockedFolderOpening(mPath) { success ->
                    if (success) {
                        tryLoadGallery(restorePosition)
                    } else {
                        finish()
                    }
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        getMediaAdapter()?.let {
            it.clearPreloads()
            it.stats = null
        }
        thumbnailStats?.stop(window)
        thumbnailStats = null
        if (mPath == FAVORITES && mIsGettingMedia) Diagnostics.event("favorites paused request=$mediaRequest")
        mIsGettingMedia = false
        binding.mediaRefreshLayout.isRefreshing = false
        storeStateVariables()
        unregisterFileUpdateListener()
        mediaRequest++
        pages = null
        readingPage = false
        whenComplete = null
        pendingNotification = false
        pendingPull = false
        mCurrAsyncTask?.stopFetching()
    }

    override fun onStop() {
        super.onStop()

        if (config.temporarilyShowHidden || config.tempSkipDeleteConfirmation) {
            mTempShowHiddenHandler.postDelayed({
                config.temporarilyShowHidden = false
                config.tempSkipDeleteConfirmation = false
                config.tempSkipRecycleBin = false
            }, SHOW_TEMP_HIDDEN_DURATION)
        } else {
            mTempShowHiddenHandler.removeCallbacksAndMessages(null)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (config.showAll && !openingSourceAlbum && !isChangingConfigurations) {
            config.temporarilyShowHidden = false
            config.tempSkipDeleteConfirmation = false
            config.tempSkipRecycleBin = false
        }

        mTempShowHiddenHandler.removeCallbacksAndMessages(null)
    }

    override fun onBackPressedCompat(): Boolean {
        return if (binding.mediaMenu.isSearchOpen) {
            binding.mediaMenu.closeSearch()
            true
        } else {
            if (config.showAll && !openingSourceAlbum) {
                appLockManager.lock()
            }

            false
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, resultData: Intent?) {
        if (requestCode == REQUEST_EDIT_IMAGE) {
            if (resultCode == RESULT_OK && resultData != null) {
                mMedia.clear()
                refreshItems()
            }
        }
        super.onActivityResult(requestCode, resultCode, resultData)
    }

    private fun refreshMenuItems() {
        val isDefaultFolder = !config.defaultFolder.isEmpty()
                && File(config.defaultFolder).compareTo(File(mPath)) == 0

        binding.mediaMenu.requireToolbar().menu.apply {
            findItem(R.id.only_show_favorites).apply {
                isVisible = isAlbum
                isChecked = favoritesOnly
            }
            findItem(R.id.group).isVisible = !config.scrollHorizontally

            findItem(R.id.empty_recycle_bin).isVisible = mPath == RECYCLE_BIN
            findItem(R.id.empty_disable_recycle_bin).isVisible = mPath == RECYCLE_BIN
            findItem(R.id.restore_all_files).isVisible = mPath == RECYCLE_BIN

            findItem(R.id.folder_view).isVisible = mShowAll
            findItem(R.id.open_camera).isVisible = mShowAll
            findItem(R.id.about).isVisible = mShowAll
            findItem(R.id.gallery_cleanup).isVisible = mShowAll && !mIsGetAnyIntent && !mIsGetImageIntent && !mIsGetVideoIntent
            findItem(R.id.create_new_folder).isVisible =
                !mShowAll && mPath != RECYCLE_BIN && mPath != FAVORITES
            findItem(R.id.open_recycle_bin).isVisible = config.useRecycleBin && mPath != RECYCLE_BIN

            findItem(R.id.temporarily_show_hidden).isVisible = !config.shouldShowHidden
            findItem(R.id.stop_showing_hidden).isVisible =
                (!isRPlus() || isExternalStorageManager()) && config.temporarilyShowHidden

            findItem(R.id.set_as_default_folder).isVisible = !isDefaultFolder
            findItem(R.id.unset_as_default_folder).isVisible = isDefaultFolder

            val viewType = config.getFolderViewType(if (mShowAll) SHOW_ALL else mPath)
            findItem(R.id.column_count).isVisible = viewType == VIEW_TYPE_GRID
            findItem(R.id.toggle_filename).isVisible = viewType == VIEW_TYPE_GRID
        }
    }

    private fun setupOptionsMenu() {
        binding.mediaMenu.requireToolbar().inflateMenu(R.menu.menu_media)
        binding.mediaMenu.toggleHideOnScroll(!config.scrollHorizontally)
        binding.mediaMenu.setupMenu()

        binding.mediaMenu.onSearchTextChangedListener = { text ->
            if (text.isNotEmpty()) pendingLocation = null
            mLastSearchedText = text
            searchQueryChanged(text)
            binding.mediaRefreshLayout.isEnabled = text.isEmpty() && config.enablePullToRefresh
        }

        binding.mediaMenu.requireToolbar().setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                R.id.sort -> showSortingDialog()
                R.id.filter -> showFilterMediaDialog()
                R.id.only_show_favorites -> toggleAlbumFavorites()
                R.id.empty_recycle_bin -> emptyRecycleBin()
                R.id.empty_disable_recycle_bin -> emptyAndDisableRecycleBin()
                R.id.restore_all_files -> restoreAllFiles()
                R.id.toggle_filename -> toggleFilenameVisibility()
                R.id.open_camera -> launchCamera()
                R.id.folder_view -> switchToFolderView()
                R.id.change_view_type -> changeViewType()
                R.id.group -> showGroupByDialog()
                R.id.create_new_folder -> createNewFolder()
                R.id.gallery_cleanup -> startActivity(Intent(this, GalleryCleanupActivity::class.java))
                R.id.open_recycle_bin -> openRecycleBin()
                R.id.temporarily_show_hidden -> tryToggleTemporarilyShowHidden()
                R.id.stop_showing_hidden -> tryToggleTemporarilyShowHidden()
                R.id.column_count -> changeColumnCount()
                R.id.set_as_default_folder -> setAsDefaultFolder()
                R.id.unset_as_default_folder -> unsetAsDefaultFolder()
                R.id.slideshow -> startSlideshow()
                R.id.settings -> launchSettings()
                R.id.about -> launchAbout()
                else -> return@setOnMenuItemClickListener false
            }
            return@setOnMenuItemClickListener true
        }
    }

    private fun startSlideshow() = withCompleteMedia { launchSlideshow() }

    private fun launchSlideshow() {
        val first = mMedia.firstOrNull { it is Medium } as? Medium ?: return
        hideKeyboard()
        openInViewPager(first.path, slideshow = true)
    }

    private fun updateMenuColors() {
        binding.mediaMenu.updateColors()
    }

    private fun storeStateVariables() {
        mStoredTextColor = getProperTextColor()
        mStoredPrimaryColor = getProperPrimaryColor()
        config.apply {
            mStoredAnimateGifs = animateGifs
            mStoredCropThumbnails = cropThumbnails
            mStoredScrollHorizontally = scrollHorizontally
            mStoredShowFileTypes = showThumbnailFileTypes
            mStoredMarkFavoriteItems = markFavoriteItems
            mStoredThumbnailSpacing = thumbnailSpacing
            mStoredRoundedCorners = fileRoundedCorners
            mShowAll = showAll && !openingSourceAlbum && mPath != RECYCLE_BIN && mPath != FAVORITES
        }
    }

    private fun searchQueryChanged(text: String) {
        if (text.isEmpty()) {
            handleGridSpacing()
            getMediaAdapter()?.updateMedia(mMedia)
            val emptyFavorites = favoritesOnly && mMedia.isEmpty() && !mIsGettingMedia
            if (emptyFavorites) binding.mediaEmptyTextPlaceholder.setText(R.string.no_album_favorites)
            binding.mediaEmptyTextPlaceholder.beVisibleIf(emptyFavorites)
            binding.mediaFastscroller.beVisibleIf(!emptyFavorites)
            return
        }
        if (pages != null) {
            withCompleteMedia { searchQueryChanged(mLastSearchedText) }
            return
        }
        val request = mediaRequest
        val snapshot = mMedia
        ensureBackgroundThread {
            try {
                val filtered = snapshot
                    .filter { it is Medium && it.name.contains(text, true) } as ArrayList
                filtered.sortBy { it is Medium && !it.name.startsWith(text, true) }
                val grouped = MediaFetcher(applicationContext).groupMedia(
                    media = filtered as ArrayList<Medium>, path = mPath
                )
                runOnUiThread {
                    if (request != mediaRequest || text != mLastSearchedText || snapshot !== mMedia) return@runOnUiThread
                    if (grouped.isEmpty()) {
                        binding.mediaEmptyTextPlaceholder.text =
                            getString(org.fossify.commons.R.string.no_items_found)
                        binding.mediaEmptyTextPlaceholder.beVisible()
                        binding.mediaFastscroller.beGone()
                    } else {
                        binding.mediaEmptyTextPlaceholder.beGone()
                        binding.mediaFastscroller.beVisible()
                    }

                    handleGridSpacing(grouped)
                    getMediaAdapter()?.updateMedia(grouped)
                }
            } catch (ignored: Exception) {
            }
        }
    }

    private fun tryLoadGallery(restorePosition: Int) {
        requestMediaPermissions {
            val dirName = when (mPath) {
                FAVORITES -> getString(org.fossify.commons.R.string.favorites)
                RECYCLE_BIN -> getString(org.fossify.commons.R.string.recycle_bin)
                config.OTGPath -> getString(org.fossify.commons.R.string.usb)
                else -> getHumanizedFilename(mPath)
            }

            val searchHint = if (mShowAll) {
                getString(org.fossify.commons.R.string.search_files)
            } else {
                getString(org.fossify.commons.R.string.search_in_placeholder, dirName)
            }

            binding.mediaMenu.updateHintText(searchHint)
            if (!mShowAll) {
                binding.mediaMenu.toggleForceArrowBackIcon(true)
                binding.mediaMenu.onNavigateBackClickListener = {
                    performDefaultBack()
                }
            }

            if (mShowLoadingIndicator) {
                binding.loadingIndicator.show()
                mShowLoadingIndicator = false
            }

            getMedia(restorePosition = restorePosition)
            setupLayoutManager()
        }
    }

    private fun getMediaAdapter() = binding.mediaGrid.adapter as? MediaAdapter

    private fun setupAdapter() {
        if (!mShowAll && !favoritesOnly && isDirEmpty()) {
            return
        }

        val currAdapter = binding.mediaGrid.adapter
        if (currAdapter == null) {
            initZoomListener()
            MediaAdapter(
                activity = this,
                media = mMedia.clone() as ArrayList<ThumbnailItem>,
                listener = this,
                isAGetIntent = mIsGetImageIntent || mIsGetVideoIntent || mIsGetAnyIntent,
                allowMultiplePicks = mAllowPickingMultiple,
                path = mPath,
                recyclerView = binding.mediaGrid
            ) {
                if (it is Medium && !isFinishing) {
                    itemClicked(it.path)
                }
            }.apply {
                stats = thumbnailStats
                loadAll = ::withCompleteMedia
                setupZoomListener(mZoomListener)
                binding.mediaGrid.adapter = this
            }

            val viewType = config.getFolderViewType(if (mShowAll) SHOW_ALL else mPath)
            if (viewType == VIEW_TYPE_LIST && areSystemAnimationsEnabled) {
                binding.mediaGrid.scheduleLayoutAnimation()
            }

            setupLayoutManager()
            handleGridSpacing()
            if (mLastSearchedText.isNotEmpty()) searchQueryChanged(mLastSearchedText)
        } else if (mLastSearchedText.isEmpty()) {
            (currAdapter as MediaAdapter).updateMedia(mMedia)
            handleGridSpacing()
        } else {
            searchQueryChanged(mLastSearchedText)
        }

        setupScrollDirection()
    }

    private fun setupScrollDirection() {
        val viewType = config.getFolderViewType(if (mShowAll) SHOW_ALL else mPath)
        val scrollHorizontally = config.scrollHorizontally && viewType == VIEW_TYPE_GRID
        binding.mediaFastscroller.setScrollVertically(!scrollHorizontally)
    }

    override fun onMediaChanged() {
        if (config.getFolderSorting(if (mShowAll) SHOW_ALL else mPath) and SORT_BY_RANDOM != 0) return
        if (!mShowAll) libraryIndex.changed(mPath)
        getMedia(fromNotification = true)
    }

    private fun showSortingDialog() {
        ChangeSortingDialog(this, false, true, mPath) {
            mLoadedInitialPhotos = false
            binding.mediaGrid.adapter = null
            getMedia()
        }
    }

    private fun toggleAlbumFavorites() {
        pendingLocation = null
        favoritesOnly = !favoritesOnly
        config.setAlbumFavoritesOnly(mPath, favoritesOnly)
        refreshMenuItems()
        // Invalidate any in-flight page, and never hand off the previous unfiltered list.
        mLoadedInitialPhotos = false
        mMedia = arrayListOf()
        getMediaAdapter()?.updateMedia(mMedia)
        binding.mediaEmptyTextPlaceholder.beGone()
        binding.mediaEmptyTextPlaceholder2.beGone()
        binding.loadingIndicator.show()
        getMedia()
    }

    private fun showFilterMediaDialog() {
        if (deferCleanupWrite { showFilterMediaDialog() }) return
        FilterMediaDialog(this) {
            mLoadedInitialPhotos = false
            binding.mediaRefreshLayout.isRefreshing = true
            binding.mediaGrid.adapter = null
            getMedia()
        }
    }

    private fun emptyRecycleBin() {
        if (deferCleanupWrite { emptyRecycleBin() }) return
        showRecycleBinEmptyingDialog {
            emptyTheRecycleBin {
                finish()
            }
        }
    }

    private fun emptyAndDisableRecycleBin() {
        if (deferCleanupWrite { emptyAndDisableRecycleBin() }) return
        showRecycleBinEmptyingDialog {
            emptyAndDisableTheRecycleBin {
                finish()
            }
        }
    }

    private fun restoreAllFiles() {
        if (deferCleanupWrite { restoreAllFiles() }) return
        val paths = mMedia.filter { it is Medium }.map { (it as Medium).path } as ArrayList<String>
        showRestoreConfirmationDialog(paths.size) {
            restoreRecycleBinPaths(paths) {
                ensureBackgroundThread {
                    directoryDB.deleteDirPath(RECYCLE_BIN)
                }
                finish()
            }
        }
    }

    private fun toggleFilenameVisibility() {
        config.displayFileNames = !config.displayFileNames
        getMediaAdapter()?.updateDisplayFilenames(config.displayFileNames)
    }

    private fun switchToFolderView() {
        hideKeyboard()
        config.showAll = false
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    private fun changeViewType() {
        ChangeViewTypeDialog(this, false, mPath) {
            refreshMenuItems()
            setupLayoutManager()
            binding.mediaGrid.adapter = null
            setupAdapter()
        }
    }

    private fun showGroupByDialog() {
        ChangeGroupingDialog(this, mPath) {
            mLoadedInitialPhotos = false
            binding.mediaGrid.adapter = null
            getMedia()
        }
    }

    private fun deleteDirectoryIfEmpty() {
        if (libraryIndex.cleanupLocked) return
        if (config.deleteEmptyFolders) {
            val fileDirItem = FileDirItem(mPath, mPath.getFilenameFromPath(), true)
            if (!fileDirItem.isDownloadsFolder() && fileDirItem.isDirectory) {
                ensureBackgroundThread {
                    if (fileDirItem.getProperFileCount(this, true) == 0) {
                        tryDeleteFileDirItem(fileDirItem, true, true)
                    }
                }
            }
        }
    }

    private fun getMedia(fromNotification: Boolean = false, manual: Boolean = false, restorePosition: Int = RecyclerView.NO_POSITION) {
        registerFileUpdateListener()
        if (mIsGettingMedia && mLoadedInitialPhotos) {
            if (fromNotification) pendingNotification = true
            if (manual) {
                pendingPull = true
                binding.mediaRefreshLayout.isRefreshing = false
                toast(R.string.index_already_running)
            }
            return
        }
        val request = ++mediaRequest
        Diagnostics.event("media request=$request all=$mShowAll favorites=${mPath == FAVORITES} pull=$manual notified=$fromNotification")

        val initial = !mLoadedInitialPhotos
        mIsGettingMedia = true
        mLoadedInitialPhotos = true
        mCurrAsyncTask?.stopFetching()
        pages = null
        readingPage = false
        whenComplete = null
        if (!manual && !fromNotification && mPath != RECYCLE_BIN &&
            !mIsGetImageIntent && !mIsGetVideoIntent && !mIsGetAnyIntent && mLastSearchedText.isEmpty()) {
            val onlyFavorites = favoritesOnly
            val target = pendingLocation
            val start = SystemClock.elapsedRealtime()
            val lastVisible = (binding.mediaGrid.layoutManager as? GridLayoutManager)?.findLastVisibleItemPosition() ?: -1
            val minimum = gridLoadMinimum(initial, lastVisible, restorePosition)
            ensureBackgroundThread {
                val result = runCatching {
                    val cancelled = { mediaRequest != request }
                    if (mShowAll && !libraryIndex.sync(MediaFetcher(applicationContext), ScanTrigger.ALL_MEDIA, cancelled)) {
                        return@runCatching null
                    }
                    val source = libraryIndex.openPages(mPath, mShowAll, onlyFavorites, cancelled) ?: return@runCatching null
                    GridPages(source).takeIf { it.open(minimum, target) { mediaRequest != request } }
                }.onFailure { Diagnostics.event("grid page fallback", it) }.getOrNull()
                runOnUiThread {
                    if (request != mediaRequest || isDestroyed) return@runOnUiThread
                    if (result == null || (result.items.isEmpty() && !onlyFavorites) || mLastSearchedText.isNotEmpty()) {
                        loadUnpaged(request, initial, fromNotification, manual, synced = mShowAll)
                    } else {
                        pages = result.takeUnless { it.complete }
                        gotMedia(result.items, false, true, request)
                        binding.mediaGrid.doOnPreDraw {
                            if (mediaRequest == request) {
                                val runtime = Runtime.getRuntime()
                                Diagnostics.event("grid first rows=${result.items.size} elapsedMs=${SystemClock.elapsedRealtime() - start} " +
                                    "heapBytes=${runtime.totalMemory() - runtime.freeMemory()}")
                                it.post { loadVisiblePages() }
                            }
                        }
                        finishLoading()
                    }
                }
            }
        } else {
            loadUnpaged(request, initial, fromNotification, manual)
        }
    }

    private fun loadVisiblePages() {
        val window = pages ?: return
        if (readingPage) return
        val grid = binding.mediaGrid.layoutManager as? GridLayoutManager ?: return
        val first = grid.findFirstVisibleItemPosition()
        val last = grid.findLastVisibleItemPosition()
        val read = window.request(first, last, maxOf(48, grid.spanCount * 4)) ?: return
        val request = mediaRequest
        readingPage = true
        ensureBackgroundThread {
            val update = runCatching { read() }
                .onFailure { Diagnostics.event("grid continuation fallback", it) }.getOrNull()
            runOnUiThread {
                if (request != mediaRequest || isDestroyed || pages !== window) return@runOnUiThread
                readingPage = false
                val adapter = getMediaAdapter()
                if (update == null || adapter == null || adapter.itemCount != mMedia.size) {
                    fallbackFromPages(request)
                    return@runOnUiThread
                }
                val start = window.publish(update)
                if (update.index == null) adapter.appendMedia(update.page.items)
                else adapter.replacePage(mMedia, start, update.page.items.size)
                val layout = binding.mediaGrid.layoutManager as? GridLayoutManager
                if (layout != null) {
                    val visibleFirst = layout.findFirstVisibleItemPosition().takeIf { it >= 0 } ?: first
                    val visibleLast = layout.findLastVisibleItemPosition().takeIf { it >= visibleFirst } ?: last
                    window.trim(visibleFirst, visibleLast, adapter::isPinned) { at, size ->
                        adapter.replacePage(mMedia, at, size)
                    }
                }
                if (window.complete) pages = null
                if (whenComplete != null) loadCompleteMedia()
                else binding.mediaGrid.post { loadVisiblePages() }
            }
        }
    }

    private fun fallbackFromPages(request: Long) {
        pages = null
        mIsGettingMedia = true
        startAsyncTask(request, false, false)
    }

    // Explicit bulk operations must cover evicted pages as well as the unread tail.
    private fun withCompleteMedia(action: () -> Unit) {
        if (pages == null && !mIsGettingMedia) {
            action()
            return
        }
        whenComplete = action
        binding.mediaRefreshLayout.isRefreshing = true
        if (!mIsGettingMedia) loadCompleteMedia()
    }

    private fun loadCompleteMedia() {
        if (readingPage) return
        val window = pages
        if (window == null) {
            binding.mediaRefreshLayout.isRefreshing = false
            runPendingAction()
            return
        }
        val request = mediaRequest
        readingPage = true
        ensureBackgroundThread {
            val all = runCatching { window.readAll { mediaRequest != request } }
                .onFailure { Diagnostics.event("grid bulk fallback", it) }.getOrNull()
            runOnUiThread {
                if (request != mediaRequest || isDestroyed || pages !== window) return@runOnUiThread
                readingPage = false
                if (all == null) {
                    fallbackFromPages(request)
                    return@runOnUiThread
                }
                pages = null
                mMedia = all.items
                getMediaAdapter()?.materialize(mMedia)
                handleGridSpacing()
                binding.mediaRefreshLayout.isRefreshing = false
                runPendingAction()
            }
        }
    }

    private fun runPendingAction() {
        val action = whenComplete
        whenComplete = null
        action?.invoke()
    }

    private fun finishLoading() {
        mIsGettingMedia = false
        binding.mediaRefreshLayout.isRefreshing = false
        if (pendingPull || pendingNotification) {
            val pull = pendingPull
            pendingPull = false
            pendingNotification = false
            if (pull) getMedia(manual = true) else onMediaChanged()
        } else if (whenComplete != null) {
            loadCompleteMedia()
        }
    }

    private fun loadUnpaged(request: Long, initial: Boolean, fromNotification: Boolean, manual: Boolean, synced: Boolean = false) {
        if (!initial || mPath == FAVORITES || favoritesOnly || pendingLocation != null) {
            startAsyncTask(request, fromNotification, manual, synced)
        } else {
            getCachedMedia(
                mPath,
                mIsGetVideoIntent && !mIsGetImageIntent,
                mIsGetImageIntent && !mIsGetVideoIntent
            ) {
                if (request != mediaRequest) return@getCachedMedia
                if (it.isEmpty()) {
                    runOnUiThread {
                        if (request == mediaRequest) binding.mediaRefreshLayout.isRefreshing = true
                    }
                } else {
                    gotMedia(it, true, request = request)
                }
                runOnUiThread { if (request == mediaRequest) startAsyncTask(request, fromNotification, manual, synced) }
            }
        }
    }

    private fun startAsyncTask(request: Long, fromNotification: Boolean, manual: Boolean, synced: Boolean = false) {
        mCurrAsyncTask?.stopFetching()
        val taskFavoritesOnly = favoritesOnly
        mCurrAsyncTask = GetMediaAsynctask(
            context = applicationContext,
            mPath = mPath,
            isPickImage = mIsGetImageIntent && !mIsGetVideoIntent,
            isPickVideo = mIsGetVideoIntent && !mIsGetImageIntent,
            showAll = mShowAll,
            favoritesOnly = taskFavoritesOnly,
            previousOrder = if (taskFavoritesOnly && !manual && getMediaAdapter() != null &&
                config.getFolderSorting(mPath) and SORT_BY_RANDOM != 0) mMedia.toList() else emptyList(),
            refreshIndex = !synced,
            fromNotification = fromNotification,
            manual = manual
        ) {
            if (mediaRequest != request) return@GetMediaAsynctask
            if (mCurrAsyncTask?.failed == true) {
                mIsGettingMedia = false
                pendingPull = false
                pendingNotification = false
                binding.mediaRefreshLayout.isRefreshing = false
                binding.loadingIndicator.hide()
                toast(R.string.index_failed)
                return@GetMediaAsynctask
            }
            val indexed = mCurrAsyncTask?.fromIndex == true
            ensureBackgroundThread {
                val oldMedia = if (indexed || taskFavoritesOnly) emptyList() else mMedia.toList()
                val newMedia = it
                try {
                    if (request != mediaRequest) return@ensureBackgroundThread
                    gotMedia(newMedia, false, indexed, request)

                    if (!indexed && mPath != FAVORITES && mPath != RECYCLE_BIN && oldMedia.isNotEmpty()) {
                        pruneMissingMedia(oldMedia.asSequence().filterIsInstance<Medium>().map { it.path }, newMedia)
                    }
                } catch (e: Exception) {
                    Diagnostics.event("media refresh failed", e)
                } finally {
                    runOnUiThread {
                        if (request == mediaRequest && !isDestroyed) {
                            Diagnostics.event("media done request=$request items=${newMedia.size} indexed=$indexed")
                            finishLoading()
                        }
                    }
                }
            }
        }

        val task = checkNotNull(mCurrAsyncTask)
        if (mPath == FAVORITES) {
            if (getMediaAdapter() == null) {
                task.onFavoritePreview = { items ->
                    if (request == mediaRequest) gotMedia(items, isFromCache = true, indexed = true, request = request)
                }
            }
            // A previous folder's provider query may still occupy AsyncTask's serial queue.
            task.executeOnExecutor(AsyncTask.THREAD_POOL_EXECUTOR)
        } else {
            task.execute()
        }
    }

    private fun isDirEmpty(): Boolean {
        return if (mMedia.isEmpty() && config.filterMedia > 0) {
            if (mPath != FAVORITES && mPath != RECYCLE_BIN) {
                deleteDirectoryIfEmpty()
                deleteDBDirectory()
            }

            if (mPath == FAVORITES) {
                ensureBackgroundThread {
                    directoryDB.deleteDirPath(FAVORITES)
                }
            }

            if (mPath == RECYCLE_BIN) {
                binding.mediaEmptyTextPlaceholder.setText(org.fossify.commons.R.string.no_items_found)
                binding.mediaEmptyTextPlaceholder.beVisible()
                binding.mediaEmptyTextPlaceholder2.beGone()
            } else {
                finish()
            }

            true
        } else {
            false
        }
    }

    private fun deleteDBDirectory() {
        ensureBackgroundThread {
            try {
                directoryDB.deleteDirPath(mPath)
            } catch (ignored: Exception) {
            }
        }
    }

    private fun createNewFolder() {
        if (deferCleanupWrite { createNewFolder() }) return
        CreateNewFolderDialog(this, mPath) {
            config.tempFolderPath = it
        }
    }

    private fun tryToggleTemporarilyShowHidden() {
        if (deferCleanupWrite { tryToggleTemporarilyShowHidden() }) return
        if (config.temporarilyShowHidden) {
            toggleTemporarilyShowHidden(false)
        } else {
            if (isRPlus() && !isExternalStorageManager()) {
                GrantAllFilesDialog(this)
            } else {
                handleHiddenFolderPasswordProtection {
                    toggleTemporarilyShowHidden(true)
                }
            }
        }
    }

    private fun toggleTemporarilyShowHidden(show: Boolean) {
        mLoadedInitialPhotos = false
        config.temporarilyShowHidden = show
        getMedia()
        refreshMenuItems()
    }

    private fun setupLayoutManager() {
        val viewType = config.getFolderViewType(if (mShowAll) SHOW_ALL else mPath)
        if (viewType == VIEW_TYPE_GRID) {
            setupGridLayoutManager()
        } else {
            setupListLayoutManager()
        }
    }

    private fun setupGridLayoutManager() {
        val layoutManager = binding.mediaGrid.layoutManager as MyGridLayoutManager
        if (config.scrollHorizontally) {
            layoutManager.orientation = RecyclerView.HORIZONTAL
            binding.mediaRefreshLayout.layoutParams = RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        } else {
            layoutManager.orientation = RecyclerView.VERTICAL
            binding.mediaRefreshLayout.layoutParams = RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        layoutManager.spanCount = config.mediaColumnCnt
        val adapter = getMediaAdapter()
        layoutManager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int {
                return if (adapter?.isASectionTitle(position) == true) {
                    layoutManager.spanCount
                } else {
                    1
                }
            }
        }
    }

    private fun setupListLayoutManager() {
        val layoutManager = binding.mediaGrid.layoutManager as MyGridLayoutManager
        layoutManager.spanCount = 1
        layoutManager.orientation = RecyclerView.VERTICAL
        binding.mediaRefreshLayout.layoutParams = RelativeLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        mZoomListener = null
    }

    private fun handleGridSpacing(media: ArrayList<ThumbnailItem> = mMedia) {
        val viewType = config.getFolderViewType(if (mShowAll) SHOW_ALL else mPath)
        if (viewType == VIEW_TYPE_GRID) {
            val spanCount = config.mediaColumnCnt
            val spacing = config.thumbnailSpacing
            val useGridPosition = media.firstOrNull() is ThumbnailSection

            var currentGridDecoration: GridSpacingItemDecoration? = null
            if (binding.mediaGrid.itemDecorationCount > 0) {
                currentGridDecoration =
                    binding.mediaGrid.getItemDecorationAt(0) as GridSpacingItemDecoration
                currentGridDecoration.items = media
            }

            val newGridDecoration = GridSpacingItemDecoration(
                spanCount = spanCount,
                spacing = spacing,
                isScrollingHorizontally = config.scrollHorizontally,
                addSideSpacing = config.fileRoundedCorners,
                items = media,
                useGridPosition = useGridPosition
            )
            if (currentGridDecoration.toString() != newGridDecoration.toString()) {
                if (currentGridDecoration != null) {
                    binding.mediaGrid.removeItemDecoration(currentGridDecoration)
                }
                binding.mediaGrid.addItemDecoration(newGridDecoration)
            }
        }
    }

    private fun initZoomListener() {
        val viewType = config.getFolderViewType(if (mShowAll) SHOW_ALL else mPath)
        if (viewType == VIEW_TYPE_GRID) {
            val layoutManager = binding.mediaGrid.layoutManager as MyGridLayoutManager
            mZoomListener = object : MyRecyclerView.MyZoomListener {
                override fun zoomIn() {
                    if (layoutManager.spanCount > 1) {
                        reduceColumnCount()
                        getMediaAdapter()?.finishActMode()
                    }
                }

                override fun zoomOut() {
                    if (layoutManager.spanCount < MAX_COLUMN_COUNT) {
                        increaseColumnCount()
                        getMediaAdapter()?.finishActMode()
                    }
                }
            }
        } else {
            mZoomListener = null
        }
    }

    private fun changeColumnCount() {
        val items = ArrayList<RadioItem>()
        for (i in 1..MAX_COLUMN_COUNT) {
            items.add(
                RadioItem(
                    id = i,
                    title = resources.getQuantityString(
                        org.fossify.commons.R.plurals.column_counts, i, i
                    )
                )
            )
        }

        val currentColumnCount = (binding.mediaGrid.layoutManager as MyGridLayoutManager).spanCount
        RadioGroupDialog(this, items, currentColumnCount) {
            val newColumnCount = it as Int
            if (currentColumnCount != newColumnCount) {
                config.mediaColumnCnt = newColumnCount
                columnCountChanged()
            }
        }
    }

    private fun increaseColumnCount() {
        config.mediaColumnCnt += 1
        columnCountChanged()
    }

    private fun reduceColumnCount() {
        config.mediaColumnCnt -= 1
        columnCountChanged()
    }

    private fun columnCountChanged() {
        getMediaAdapter()?.clearPreloads()
        (binding.mediaGrid.layoutManager as MyGridLayoutManager).spanCount = config.mediaColumnCnt
        handleGridSpacing()
        refreshMenuItems()
        getMediaAdapter()?.apply {
            notifyItemRangeChanged(0, media.size)
        }
    }

    private fun isSetWallpaperIntent() = intent.getBooleanExtra(SET_WALLPAPER_INTENT, false)

    private fun itemClicked(path: String) {
        hideKeyboard()
        if (isSetWallpaperIntent()) {
            toast(R.string.setting_wallpaper)

            val wantedWidth = wallpaperDesiredMinimumWidth
            val wantedHeight = wallpaperDesiredMinimumHeight
            val ratio = wantedWidth.toFloat() / wantedHeight

            val options = RequestOptions()
                .override((wantedWidth * ratio).toInt(), wantedHeight)
                .fitCenter()

            Glide.with(this)
                .asBitmap()
                .load(File(path))
                .apply(options)
                .into(object : SimpleTarget<Bitmap>() {
                    override fun onResourceReady(
                        resource: Bitmap,
                        transition: Transition<in Bitmap>?
                    ) {
                        try {
                            WallpaperManager.getInstance(applicationContext).setBitmap(resource)
                            setResult(RESULT_OK)
                        } catch (ignored: IOException) {
                        }

                        finish()
                    }
                })
        } else if (mIsGetImageIntent || mIsGetVideoIntent || mIsGetAnyIntent) {
            Intent().apply {
                data = path.toUri()
                setResult(RESULT_OK, this)
            }
            finish()
        } else {
            mWasFullscreenViewOpen = true
            if (!path.isVideoFast()) {
                openInViewPager(path)
                return
            }

            when (config.videoPlayerType) {
                VIDEO_PLAYER_SYSTEM -> openSystemDefaultPlayer(path)
                VIDEO_PLAYER_APP -> if (config.gestureVideoPlayer) launchGesturePlayer(path) else openInViewPager(path)
                else -> openInViewPager(path) // unreachable by design
            }
        }
    }

    private fun openInViewPager(path: String, slideshow: Boolean = false) {
        Intent(this, ViewPagerActivity::class.java).apply {
            putExtra(SKIP_AUTHENTICATION, shouldSkipAuthentication())
            putExtra(PATH, path)
            putExtra(SHOW_ALL, mShowAll)
            putExtra(SHOW_FAVORITES, mPath == FAVORITES)
            putExtra(ALBUM_FAVORITES_ONLY, favoritesOnly)
            putExtra(SHOW_RECYCLE_BIN, mPath == RECYCLE_BIN)
            putExtra(IS_FROM_GALLERY, true)
            putExtra(SLIDESHOW_START_ON_ENTER, slideshow)
            putExtra(ViewerHandoff.EXTRA, ViewerHandoff.prepare(mMedia, path))
            startActivity(this)
        }
    }

    private fun openSystemDefaultPlayer(path: String) {
        openPath(
            path = path,
            forceChooser = false,
            extras = hashMapOf(SHOW_FAVORITES to (mPath == FAVORITES)).apply {
                if (path.startsWith(recycleBinPath)) put(IS_IN_RECYCLE_BIN, true)
                if (shouldSkipAuthentication()) put(SKIP_AUTHENTICATION, true)
            }
        )
    }

    private fun gotMedia(media: ArrayList<ThumbnailItem>, isFromCache: Boolean, indexed: Boolean = false, request: Long) {
        runOnUiThread {
            if (request != mediaRequest || isDestroyed) return@runOnUiThread
            val layout = binding.mediaGrid.layoutManager as? GridLayoutManager
            val first = layout?.findFirstVisibleItemPosition() ?: RecyclerView.NO_POSITION
            val anchor = if (first > 0 && mLastSearchedText.isEmpty() && getMediaAdapter() != null) {
                (first until mMedia.size).firstOrNull { mMedia[it] is Medium }
            } else null
            val path = anchor?.let { (mMedia[it] as Medium).path }
            val offset = if (anchor != null && layout != null) layout.findViewByPosition(anchor)?.let {
                if (layout.orientation == RecyclerView.HORIZONTAL) layout.getDecoratedLeft(it) - layout.paddingLeft
                else layout.getDecoratedTop(it) - layout.paddingTop
            } else null

            val target = pendingLocation
            val targetPosition = if (target == null) RecyclerView.NO_POSITION else {
                media.indexOfFirst { it is Medium && it.path == target }
            }
            if (target != null && targetPosition == RecyclerView.NO_POSITION) {
                // A vanished target must never trigger empty-directory cleanup.
                toast(R.string.album_location_unavailable)
                finish()
                return@runOnUiThread
            }
            pendingLocation = null
            mMedia = media
            binding.loadingIndicator.hide()
            binding.mediaRefreshLayout.isRefreshing = false
            binding.mediaEmptyTextPlaceholder.beVisibleIf(media.isEmpty() && !isFromCache)
            binding.mediaEmptyTextPlaceholder2.beVisibleIf(media.isEmpty() && !isFromCache)

            if (binding.mediaEmptyTextPlaceholder.isVisible()) {
                binding.mediaEmptyTextPlaceholder.setText(if (favoritesOnly) R.string.no_album_favorites else R.string.no_media_with_filters)
                binding.mediaEmptyTextPlaceholder2.setText(if (favoritesOnly) R.string.show_all_in_album else R.string.change_filters_underlined)
            }
            binding.mediaFastscroller.beVisibleIf(binding.mediaEmptyTextPlaceholder.isGone())
            setupAdapter()
            if (target != null && layout != null) {
                revealLocation(layout, targetPosition, target)
            } else if (offset != null && path != null) {
                val position = media.indexOfFirst { it is Medium && it.path == path }
                if (position >= 0 && position != anchor) layout?.scrollToPositionWithOffset(position, offset)
            }
            if (mPath == FAVORITES) Diagnostics.event("favorites display request=$request preview=$isFromCache items=${media.size}")
        }

        if (!isFromCache && !indexed) {
            val mediaToInsert = media.mapNotNull { item ->
                (item as? Medium)?.takeIf { it.deletedTS == 0L }
            }
            Thread {
                try {
                    mediaDB.insertAll(mediaToInsert)
                } catch (e: Exception) {
                }
            }.start()
        }
    }

    private fun revealLocation(layout: GridLayoutManager, position: Int, path: String) {
        val grid = binding.mediaGrid
        val extent = if (layout.orientation == RecyclerView.HORIZONTAL) grid.width else grid.height
        layout.scrollToPositionWithOffset(position, extent / 3)
        grid.doOnPreDraw {
            if (mLastSearchedText.isNotEmpty() || (mMedia.getOrNull(position) as? Medium)?.path != path) return@doOnPreDraw
            val view = layout.findViewByPosition(position) ?: return@doOnPreDraw
            val mark = GradientDrawable().apply {
                setBounds(0, 0, view.width, view.height)
                setStroke(resources.getDimensionPixelSize(org.fossify.commons.R.dimen.small_margin), getProperPrimaryColor())
                setColor(0x33FFFFFF)
            }
            view.overlay.add(mark)
            view.doOnDetach { view.overlay.remove(mark) }
            grid.postDelayed({ view.overlay.remove(mark) }, 2000)
        }
    }

    override fun tryDeleteFiles(fileDirItems: ArrayList<FileDirItem>, skipRecycleBin: Boolean) {
        val filtered = fileDirItems
            .filter { !getIsPathDirectory(it.path) && it.path.isMediaFile() } as ArrayList
        if (filtered.isEmpty()) {
            return
        }

        if (
            config.useRecycleBin
            && !skipRecycleBin
            && !filtered.first().path.startsWith(recycleBinPath)
        ) {
            val movingItems = resources.getQuantityString(
                org.fossify.commons.R.plurals.moving_items_into_bin,
                filtered.size,
                filtered.size
            )
            toast(movingItems)

            movePathsInRecycleBin(filtered.map { it.path } as ArrayList<String>) {
                if (it) {
                    deleteFilteredFiles(filtered)
                } else {
                    toast(org.fossify.commons.R.string.unknown_error_occurred)
                }
            }
        } else {
            val deletingItems = resources.getQuantityString(
                org.fossify.commons.R.plurals.deleting_items,
                filtered.size,
                filtered.size
            )
            toast(deletingItems)
            deleteFilteredFiles(filtered)
        }
    }

    private fun shouldSkipAuthentication(): Boolean {
        return intent.getBooleanExtra(SKIP_AUTHENTICATION, false)
    }

    private fun deleteFilteredFiles(filtered: ArrayList<FileDirItem>) {
        deleteFiles(filtered) {
            if (!it) {
                toast(org.fossify.commons.R.string.unknown_error_occurred)
                return@deleteFiles
            }

            val removedPaths = filtered.mapTo(HashSet()) { it.path }
            mMedia.removeAll { it is Medium && it.path in removedPaths }

            ensureBackgroundThread {
                val useRecycleBin = config.useRecycleBin
                filtered.forEach {
                    if (it.path.startsWith(recycleBinPath) || !useRecycleBin) {
                        deleteDBPath(it.path)
                    }
                }
            }

            if (pages != null || favoritesOnly) {
                libraryIndex.changed(mPath)
                getMedia()
            } else if (mMedia.isEmpty()) {
                deleteDirectoryIfEmpty()
                deleteDBDirectory()
                finish()
            }
        }
    }

    override fun refreshItems() {
        getMedia()
    }

    override fun selectedPaths(paths: ArrayList<String>) {
        Intent().apply {
            putExtra(PICKED_PATHS, paths)
            setResult(RESULT_OK, this)
        }
        finish()
    }

    override fun updateMediaGridDecoration(media: ArrayList<ThumbnailItem>) {
        var currentGridPosition = 0
        media.forEach {
            if (it is Medium) {
                it.gridPosition = currentGridPosition++
            } else if (it is ThumbnailSection) {
                currentGridPosition = 0
            }
        }

        if (binding.mediaGrid.itemDecorationCount > 0) {
            val currentGridDecoration =
                binding.mediaGrid.getItemDecorationAt(0) as GridSpacingItemDecoration
            currentGridDecoration.items = media
        }
    }

    private fun setAsDefaultFolder() {
        config.defaultFolder = mPath
        refreshMenuItems()
    }

    private fun unsetAsDefaultFolder() {
        config.defaultFolder = ""
        refreshMenuItems()
    }
}
