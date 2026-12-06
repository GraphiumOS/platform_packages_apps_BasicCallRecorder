package com.chiller3.bcr

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.paging.PagingData
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.chiller3.bcr.databinding.ActivityMainBinding
import com.chiller3.bcr.player.PlaybackService
import com.chiller3.bcr.player.PlayerViewModel
import com.chiller3.bcr.player.Recording
import com.chiller3.bcr.player.RecordingsAdapter
import com.chiller3.bcr.player.RecordingsFragment
import com.chiller3.bcr.settings.SettingsFragment
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity(),
    RecordingsAdapter.OnItemClickListener,
    RecordingsAdapter.OnSelectionChangeListener,
    RecordingsAdapter.OnActionClickListener {

    private lateinit var binding: ActivityMainBinding
    private val viewModel: PlayerViewModel by viewModels()

    private lateinit var searchResultsAdapter: RecordingsAdapter
    private var playbackService: PlaybackService? = null
    private var pendingRecordingToPlay: Recording? = null
    private val handler = Handler(Looper.getMainLooper())

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as PlaybackService.LocalBinder
            playbackService = binder.getService()
            pendingRecordingToPlay?.let { recording ->
                val playlist = viewModel.searchResults.value ?: emptyList()
                playbackService?.play(recording, playlist)
                pendingRecordingToPlay = null
            }
            updateUI()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            playbackService = null
        }
    }

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            updateUI()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.main) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, 0, systemBars.right, 0)
            insets
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.searchBar) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val params = v.layoutParams as android.view.ViewGroup.MarginLayoutParams
            params.topMargin = systemBars.top + (16 * resources.displayMetrics.density).toInt()
            v.layoutParams = params
            insets
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.toolbar2) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(v.paddingLeft, systemBars.top, v.paddingRight, v.paddingBottom)
            insets
        }

        setupViewPagerAndNav()
        setupSearch()
        setupMiniPlayer()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (binding.searchView.isShowing) {
                    binding.searchView.hide()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        // Observe search results for search overlay
        viewModel.searchResults.observe(this) { list ->
            lifecycleScope.launch {
                searchResultsAdapter.submitData(PagingData.from(list))
            }
        }

        // Bind PlaybackService
        Intent(this, PlaybackService::class.java).also { intent ->
            // Only bound: PlaybackService starts itself when something plays. Starting it as a
            // foreground service here made it promise a notification on every launch.
            bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }

        ContextCompat.registerReceiver(
            this,
            stateReceiver,
            IntentFilter(PlaybackService.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onResume() {
        super.onResume()
        updateUI()
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterReceiver(stateReceiver)
        unbindService(connection)
    }

    private fun setupViewPagerAndNav() {
        val adapter = object : FragmentStateAdapter(this) {
            override fun getItemCount(): Int = 2
            override fun createFragment(position: Int): Fragment {
                return when (position) {
                    0 -> RecordingsFragment()
                    else -> SettingsFragment()
                }
            }
        }
        binding.viewPager.adapter = adapter

        binding.viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                when (position) {
                    0 -> binding.toolbar2.visibility = View.GONE
                    1 -> binding.toolbar2.visibility = View.GONE
                }
                binding.bottomNavigation.menu.getItem(position).isChecked = true
            }
        })

        binding.bottomNavigation.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_recordings -> {
                    binding.viewPager.currentItem = 0
                    binding.toolbar2.visibility = View.GONE
                    true
                }
                R.id.nav_settings -> {
                    binding.viewPager.currentItem = 1
                    binding.toolbar2.visibility = View.GONE
                    true
                }
                else -> false
            }
        }
    }

    private fun setupSearch() {
        binding.searchView.setupWithSearchBar(binding.searchBar)

        searchResultsAdapter = RecordingsAdapter(this, this, this)
        binding.searchResultsRecyclerView.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = searchResultsAdapter
        }

        binding.searchView.editText.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                // Searching doesn't stop what is playing.
                viewModel.setSearchQuery(s?.toString())
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
    }

    fun playRecording(recording: Recording) {
        val playlist = viewModel.searchResults.value ?: emptyList()
        val service = playbackService
        if (service != null) {
            service.play(recording, playlist)
            updateUI()
        } else {
            pendingRecordingToPlay = recording
            Intent(this, PlaybackService::class.java).also { intent ->
                bindService(intent, connection, Context.BIND_AUTO_CREATE)
            }
        }
    }

    private fun setupMiniPlayer() {
        binding.buttonPlayerPlayPause.setOnClickListener {
            playbackService?.togglePlayback()
        }
        binding.buttonPlayerRewind.setOnClickListener {
            playbackService?.rewind()
        }
        binding.buttonPlayerFf.setOnClickListener {
            playbackService?.fastForward()
        }
        binding.buttonPlayerPrev.setOnClickListener {
            playbackService?.skipPrevious()
        }
        binding.buttonPlayerNext.setOnClickListener {
            playbackService?.skipNext()
        }
        binding.buttonPlayerClose.setOnClickListener {
            playbackService?.stopPlayback()
        }
        binding.buttonPlayerSpeed.setOnClickListener {
            val service = playbackService ?: return@setOnClickListener
            val currentSpeed = service.getSpeed()
            val nextSpeed = when (currentSpeed) {
                1.0f -> 1.5f
                1.5f -> 2.0f
                2.0f -> 0.5f
                0.5f -> 1.0f
                else -> 1.0f
            }
            service.setSpeed(nextSpeed)
            updateUI()
        }
        binding.playerSeekBar.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    playbackService?.seekTo(progress.toLong())
                }
            }
            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {}
        })
    }

    private val updateProgressAction = object : Runnable {
        override fun run() {
            val service = playbackService
            if (service != null) {
                val currentPosition = service.getCurrentPosition()
                val duration = service.getDuration()
                binding.playerSeekBar.max = duration.toInt()
                binding.playerSeekBar.progress = currentPosition.toInt()

                val currentTime = formatTime(currentPosition)
                val totalTime = formatTime(duration)
                binding.textViewPlayerTime.text = getString(R.string.player_time_format, currentTime, totalTime)
            }
            handler.postDelayed(this, 1000)
        }
    }

    private fun formatTime(millis: Long): String {
        val hours = TimeUnit.MILLISECONDS.toHours(millis)
        val minutes = TimeUnit.MILLISECONDS.toMinutes(millis) % 60
        val seconds = TimeUnit.MILLISECONDS.toSeconds(millis) % 60
        return if (hours > 0) {
            String.format(Locale.getDefault(), "%02d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
        }
    }

    private fun updateUI() {
        val service = playbackService ?: run {
            binding.playerLayout.visibility = View.GONE
            handler.removeCallbacks(updateProgressAction)
            return
        }
        val currentRecording = service.getCurrentRecording()
        val isPlaying = service.isPlaying()

        if (currentRecording != null) {
            binding.playerLayout.visibility = View.VISIBLE
            binding.textViewPlayerFilename.text = currentRecording.readableName
            binding.buttonPlayerPlayPause.setIconResource(
                if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play_arrow
            )
            binding.buttonPlayerSpeed.text = getString(R.string.player_speed_format, service.getSpeed())
            binding.buttonPlayerPlayPause.contentDescription = getString(
                if (isPlaying) R.string.notification_action_pause else R.string.notification_action_resume)
            if (isPlaying) {
                handler.removeCallbacks(updateProgressAction)
                handler.post(updateProgressAction)
            } else {
                handler.removeCallbacks(updateProgressAction)
            }
        } else {
            binding.playerLayout.visibility = View.GONE
            handler.removeCallbacks(updateProgressAction)
        }
    }

    override fun onItemClick(recording: Recording) {
        if (binding.searchView.isShowing) {
            binding.searchView.hide()
        }
        playRecording(recording)
    }

    override fun onShareClick(recording: Recording) {}
    override fun onRenameClick(recording: Recording) {}
    override fun onDeleteClick(recording: Recording) {}
    override fun onItemLongClick(recording: Recording): Boolean = false
    override fun onSelectionChanged(selectedItemCount: Int) {}
}
