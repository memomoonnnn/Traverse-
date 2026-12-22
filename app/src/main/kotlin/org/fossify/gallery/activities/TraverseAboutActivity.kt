package org.fossify.gallery.activities

import android.os.Bundle
import org.fossify.commons.activities.ContributorsActivity
import org.fossify.commons.activities.FAQActivity
import org.fossify.commons.activities.LicenseActivity
import org.fossify.commons.extensions.launchViewIntent
import org.fossify.commons.extensions.updateTextColors
import org.fossify.commons.extensions.viewBinding
import org.fossify.commons.helpers.*
import org.fossify.gallery.BuildConfig
import org.fossify.gallery.R
import org.fossify.gallery.databinding.ActivityTraverseAboutBinding
import org.fossify.gallery.extensions.galleryFaq

class TraverseAboutActivity : SimpleActivity() {
    private val binding by viewBinding(ActivityTraverseAboutBinding::inflate)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        setupEdgeToEdge(padTopSystem = listOf(binding.appbar), padBottomSystem = listOf(binding.scroll))
        setupMaterialScrollListener(binding.scroll, binding.appbar)

        val project = "https://github.com/memomoonnnn/Traverse-"
        binding.version.text = getString(R.string.traverse_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
        binding.source.setOnClickListener { launchViewIntent(project) }
        binding.issues.setOnClickListener { launchViewIntent("$project/issues") }
        binding.upstream.setOnClickListener { launchViewIntent("https://github.com/FossifyOrg/Gallery") }
        binding.contributors.setOnClickListener { startActivity(commonsIntent(ContributorsActivity::class.java)) }
        binding.faq.setOnClickListener {
            startActivity(commonsIntent(FAQActivity::class.java).putExtra(APP_FAQ, galleryFaq()))
        }
        binding.licenses.setOnClickListener {
            val licenses = LICENSE_GLIDE or LICENSE_CROPPER or LICENSE_RTL or LICENSE_SUBSAMPLING or LICENSE_PATTERN or
                LICENSE_REPRINT or LICENSE_GIF_DRAWABLE or LICENSE_PICASSO or LICENSE_EXOPLAYER or LICENSE_SANSELAN or
                LICENSE_FILTERS or LICENSE_GESTURE_VIEWS or LICENSE_APNG
            startActivity(commonsIntent(LicenseActivity::class.java).putExtra(APP_LICENSES, licenses))
        }
    }

    override fun onResume() {
        super.onResume()
        setupTopAppBar(binding.appbar, NavigationIcon.Arrow)
        updateTextColors(binding.content)
    }
}
