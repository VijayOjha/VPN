package com.freevpn

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.freevpn.databinding.ActivityMainBinding

/**
 * Single activity that hosts the FreeVPN home screen.
 *
 * The UI itself lives in [com.freevpn.ui.MainFragment], which is mounted
 * through the FragmentContainerView declared in activity_main.xml.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }
}