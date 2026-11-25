package app.afterlight.rescue

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.afterlight.rescue.ui.AfterlightAppUi

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val node = (application as AfterlightApp).spikeNode
        setContent { AfterlightAppUi(node) }
    }
}
