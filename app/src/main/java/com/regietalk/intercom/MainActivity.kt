package com.regietalk.intercom

import android.Manifest
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

class MainActivity : ComponentActivity() {
    private lateinit var engine: CrewIntercomEngine
    private lateinit var nameField: EditText
    private lateinit var sessionField: EditText
    private lateinit var statusText: TextView
    private lateinit var roomList: LinearLayout
    private lateinit var homePanel: LinearLayout
    private lateinit var sessionPanel: LinearLayout
    private lateinit var operatorGrid: LinearLayout
    private lateinit var speakerText: TextView
    private lateinit var selectedTargetText: TextView
    private lateinit var sessionTitle: TextView
    private lateinit var crewCount: TextView
    private lateinit var callButton: TextView
    private lateinit var cutButton: TextView

    private var myId = "director"
    private var myName = "Régie"
    private var selectedTarget = "*"
    private var micRequested = false
    private var connectedPeers: List<CrewIntercomEngine.CrewPeer> = emptyList()

    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        Toast.makeText(
            this,
            if (granted) "Micro autorisé. Appuie sur APPEL pour ouvrir le micro." else "L’accès au micro est nécessaire pour l’intercom.",
            Toast.LENGTH_LONG
        ).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(12, 18, 23)
        window.navigationBarColor = Color.rgb(12, 18, 23)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        engine = CrewIntercomEngine(this, object : CrewIntercomEngine.Listener {
            override fun onStatus(message: String) {
                statusText.text = message
                if (message.contains("occupé", ignoreCase = true) ||
                    message.contains("impossible", ignoreCase = true) ||
                    message.contains("interrompu", ignoreCase = true) ||
                    message.contains("perdue", ignoreCase = true)
                ) {
                    micRequested = false
                    updateTransmitControls(false)
                }
            }

            override fun onRoomsChanged(rooms: List<CrewIntercomEngine.FoundRoom>) {
                renderRooms(rooms)
            }

            override fun onPeersChanged(peers: List<CrewIntercomEngine.CrewPeer>) {
                connectedPeers = peers
                renderOperators()
            }

            override fun onSpeakerChanged(speakerId: String?, targetId: String?) {
                renderSpeaker(speakerId, targetId)
            }

            override fun onConnected(sessionName: String, localId: String, isHost: Boolean) {
                myId = localId
                myName = nameField.text.toString().trim().ifBlank { if (isHost) "Régie" else "Opérateur" }
                selectedTarget = "*"
                micRequested = false
                sessionTitle.text = sessionName
                homePanel.visibility = View.GONE
                sessionPanel.visibility = View.VISIBLE
                statusText.text = if (isHost) {
                    "Régie active · réseau local utilisé par le prototype actuel"
                } else {
                    "Connecté · réception automatique"
                }
                renderOperators()
                renderSpeaker(null, null)
                updateTransmitControls(false)
            }

            override fun onPermissionNeeded() {
                microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
            }
        })
        buildUi()
    }

    private fun buildUi() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.rgb(12, 18, 23))
            isFillViewport = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(22))
        }
        scroll.addView(root)

        val brandRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val mark = TextView(this).apply {
            text = "D"
            textSize = 23f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(12, 18, 23))
            gravity = Gravity.CENTER
            background = rounded(Color.rgb(91, 211, 190), 13)
        }
        brandRow.addView(mark, LinearLayout.LayoutParams(dp(46), dp(46)))
        val brandText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        brandText.addView(label("DSK INTERCOM", 19f, Color.WHITE, true))
        brandText.addView(label("TALKIE-WALKIE NUMÉRIQUE", 10f, Color.rgb(145, 163, 173), true))
        brandRow.addView(brandText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        brandRow.addView(label("ANDROID", 9f, Color.rgb(91, 211, 190), true))
        root.addView(brandRow)
        root.addView(space(18))

        statusText = label("Prêt · crée une régie ou recherche une session", 12f, Color.rgb(197, 210, 216), false).apply {
            setPadding(dp(12), dp(11), dp(12), dp(11))
            background = rounded(Color.rgb(27, 39, 47), 10)
        }
        root.addView(statusText, fullWidth())
        root.addView(space(16))

        homePanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        homePanel.addView(label("IDENTIFICATION DU POSTE", 10f, Color.rgb(145, 163, 173), true))
        homePanel.addView(space(7))
        nameField = editField("Nom du poste", "Régie")
        homePanel.addView(nameField, fullWidth())
        homePanel.addView(space(13))
        homePanel.addView(label("NOM DE LA SESSION", 10f, Color.rgb(145, 163, 173), true))
        homePanel.addView(space(7))
        sessionField = editField("Ex. Culte du dimanche", "Culte")
        homePanel.addView(sessionField, fullWidth())
        homePanel.addView(space(16))

        val hostButton = actionButton("CRÉER UNE RÉGIE", primary = true)
        hostButton.setOnClickListener {
            val name = nameField.text.toString().trim().ifBlank { "Régie" }
            val session = sessionField.text.toString().trim().ifBlank { "Culte" }
            engine.hostSession(name, session)
        }
        homePanel.addView(hostButton, fullWidth(54))
        homePanel.addView(space(9))
        val searchButton = actionButton("RECHERCHER UNE RÉGIE")
        searchButton.setOnClickListener { engine.startDiscovery() }
        homePanel.addView(searchButton, fullWidth(48))
        homePanel.addView(space(13))
        homePanel.addView(label(
            "Le prototype actuel utilise le réseau Wi-Fi local ou un hotspot, sans Internet ni forfait mobile. Le transport Bluetooth reste à développer.",
            11f, Color.rgb(133, 153, 163), false
        ))
        homePanel.addView(space(18))
        homePanel.addView(label("RÉGIES DISPONIBLES", 10f, Color.rgb(145, 163, 173), true))
        homePanel.addView(space(7))
        roomList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        homePanel.addView(roomList, fullWidth())
        root.addView(homePanel)

        sessionPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        val radioDisplay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(17), dp(15), dp(17), dp(15))
            background = rounded(Color.rgb(35, 53, 61), 15, Color.rgb(63, 91, 98))
        }
        val displayTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        displayTop.addView(label("SESSION RADIO", 9f, Color.rgb(176, 198, 205), true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        crewCount = label("1 / 6 POSTES", 10f, Color.rgb(112, 224, 169), true)
        displayTop.addView(crewCount)
        radioDisplay.addView(displayTop)
        radioDisplay.addView(space(9))
        sessionTitle = label("CULTE", 13f, Color.rgb(206, 222, 225), true)
        radioDisplay.addView(sessionTitle)
        radioDisplay.addView(space(2))
        radioDisplay.addView(label("CANAL DE COMMUNICATION", 9f, Color.rgb(154, 180, 188), true))
        radioDisplay.addView(space(1))
        selectedTargetText = label("TOUS LES POSTES", 25f, Color.rgb(174, 244, 211), true)
        radioDisplay.addView(selectedTargetText)
        radioDisplay.addView(space(8))
        speakerText = label("●  EN ÉCOUTE · CANAL LIBRE", 11f, Color.rgb(112, 224, 169), true)
        radioDisplay.addView(speakerText)
        sessionPanel.addView(radioDisplay, fullWidth())
        sessionPanel.addView(space(19))

        sessionPanel.addView(label("COMMANDES RADIO", 10f, Color.rgb(145, 163, 173), true))
        sessionPanel.addView(space(9))
        val controlsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        callButton = transmitButton("APPEL", "MICRO OUVERT", Color.rgb(29, 145, 83), Color.WHITE)
        callButton.setOnClickListener {
            if (!micRequested) {
                callButton.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                statusText.text = "Demande d’émission · attente de l’autorisation du canal"
                engine.startTalking(selectedTarget)
            }
        }
        cutButton = transmitButton("COUPÉ", "MICRO FERMÉ", Color.rgb(174, 48, 55), Color.WHITE)
        cutButton.setOnClickListener {
            engine.stopTalking()
            micRequested = false
            updateTransmitControls(false)
            speakerText.text = "●  MICRO COUPÉ · EN ÉCOUTE"
            speakerText.setTextColor(Color.rgb(112, 224, 169))
        }
        controlsRow.addView(callButton, LinearLayout.LayoutParams(0, dp(104), 1f).apply { rightMargin = dp(7) })
        controlsRow.addView(cutButton, LinearLayout.LayoutParams(0, dp(104), 1f).apply { leftMargin = dp(7) })
        sessionPanel.addView(controlsRow, fullWidth())
        sessionPanel.addView(space(21))

        val keypadHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        keypadHeader.addView(label("SÉLECTION DES OPÉRATEURS", 10f, Color.rgb(145, 163, 173), true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        keypadHeader.addView(label("PAVÉ 1–6", 9f, Color.rgb(91, 211, 190), true))
        sessionPanel.addView(keypadHeader)
        sessionPanel.addView(space(9))
        operatorGrid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sessionPanel.addView(operatorGrid, fullWidth())
        sessionPanel.addView(space(12))

        val allButton = actionButton("APPEL GÉNÉRAL · TOUS LES POSTES")
        allButton.setOnClickListener {
            selectedTarget = "*"
            selectedTargetText.text = "TOUS LES POSTES"
            renderOperators()
        }
        sessionPanel.addView(allButton, fullWidth(46))
        sessionPanel.addView(space(12))

        val leaveButton = actionButton("QUITTER LA SESSION", danger = true)
        leaveButton.setOnClickListener { leaveCurrentSession() }
        sessionPanel.addView(leaveButton, fullWidth(46))
        root.addView(sessionPanel)

        setContentView(scroll)
    }

    private fun renderRooms(rooms: List<CrewIntercomEngine.FoundRoom>) {
        roomList.removeAllViews()
        if (rooms.isEmpty()) {
            roomList.addView(label("Aucune régie détectée pour le moment.", 11f, Color.rgb(133, 153, 163), false).apply {
                setPadding(dp(8), dp(10), dp(8), dp(10))
            })
            return
        }
        rooms.forEach { room ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(9), dp(10))
                background = rounded(Color.rgb(24, 35, 42), 11)
            }
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            info.addView(label(room.sessionName, 14f, Color.WHITE, true))
            info.addView(label("Régie : ${room.hostName}", 10f, Color.rgb(145, 163, 173), false))
            row.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val join = actionButton("REJOINDRE", primary = true, compact = true)
            join.setOnClickListener {
                val name = nameField.text.toString().trim().ifBlank { "Opérateur" }
                engine.joinRoom(room, name)
            }
            row.addView(join, LinearLayout.LayoutParams(dp(102), dp(42)))
            val params = fullWidth()
            params.bottomMargin = dp(8)
            roomList.addView(row, params)
        }
    }

    private fun renderOperators() {
        if (!::operatorGrid.isInitialized) return
        operatorGrid.removeAllViews()
        val ordered = connectedPeers.sortedBy { if (it.isDirector) 0 else 1 }
        crewCount.text = "${connectedPeers.size} / 6 POSTES"
        if (selectedTarget != "*" && ordered.none { it.id == selectedTarget }) {
            selectedTarget = "*"
            selectedTargetText.text = "TOUS LES POSTES"
        }

        val slots = (0 until 6).map { index -> ordered.getOrNull(index) }
        slots.chunked(3).forEachIndexed { rowIndex, rowPeers ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            rowPeers.forEachIndexed { columnIndex, peer ->
                val slotIndex = rowIndex * 3 + columnIndex + 1
                val title = when {
                    peer == null -> "EN ATTENTE"
                    peer.isDirector -> "RÉGIE"
                    else -> peer.name.uppercase().take(13)
                }
                val tile = operatorButton(slotIndex, title, peer != null && peer.id == selectedTarget, peer != null)
                tile.setOnClickListener {
                    if (peer != null && peer.id != myId) {
                        selectedTarget = peer.id
                        selectedTargetText.text = title
                        renderOperators()
                    } else if (peer != null) {
                        Toast.makeText(this, "C’est votre propre poste.", Toast.LENGTH_SHORT).show()
                    }
                }
                row.addView(tile, LinearLayout.LayoutParams(0, dp(76), 1f).apply {
                    if (columnIndex > 0) leftMargin = dp(7)
                    if (columnIndex < 2) rightMargin = dp(7)
                })
            }
            val rowParams = fullWidth()
            if (rowIndex > 0) rowParams.topMargin = dp(8)
            operatorGrid.addView(row, rowParams)
        }
    }

    private fun renderSpeaker(speakerId: String?, targetId: String?) {
        if (!::speakerText.isInitialized) return
        if (speakerId.isNullOrBlank()) {
            speakerText.text = "●  EN ÉCOUTE · CANAL LIBRE"
            speakerText.setTextColor(Color.rgb(112, 224, 169))
            micRequested = false
            updateTransmitControls(false)
            return
        }
        val speakerName = connectedPeers.firstOrNull { it.id == speakerId }?.name
            ?: if (speakerId == myId) myName else "Un opérateur"
        val destination = if (targetId == "*") "tous les postes"
            else connectedPeers.firstOrNull { it.id == targetId }?.name ?: "un poste privé"
        if (speakerId == myId) {
            micRequested = true
            speakerText.text = "●  VOUS TRANSMETTEZ VERS ${destination.uppercase()}"
            speakerText.setTextColor(Color.rgb(174, 244, 211))
            updateTransmitControls(true)
        } else {
            micRequested = false
            speakerText.text = "●  ${speakerName.uppercase()} TRANSMET"
            speakerText.setTextColor(Color.rgb(255, 207, 125))
            updateTransmitControls(false)
        }
    }

    private fun updateTransmitControls(open: Boolean) {
        if (!::callButton.isInitialized || !::cutButton.isInitialized) return
        callButton.alpha = if (open) 0.62f else 1f
        cutButton.alpha = if (open) 1f else 0.62f
    }

    private fun leaveCurrentSession() {
        engine.stopTalking()
        micRequested = false
        engine.leaveSession()
        connectedPeers = emptyList()
        sessionPanel.visibility = View.GONE
        homePanel.visibility = View.VISIBLE
        roomList.removeAllViews()
        statusText.text = "Déconnecté · aucune communication téléphonique"
    }

    private fun transmitButton(title: String, subtitle: String, color: Int, textColor: Int): TextView =
        TextView(this).apply {
            text = "$title\n$subtitle"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor)
            gravity = Gravity.CENTER
            setLineSpacing(dp(3).toFloat(), 1f)
            background = rounded(color, 16)
            elevation = dp(3).toFloat()
            isClickable = true
            isFocusable = true
            setPadding(dp(8), dp(10), dp(8), dp(10))
        }

    private fun operatorButton(number: Int, title: String, selected: Boolean, connected: Boolean): TextView =
        TextView(this).apply {
            text = "$number\n$title"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setLineSpacing(dp(3).toFloat(), 1f)
            setTextColor(if (connected) Color.WHITE else Color.rgb(111, 128, 137))
            background = rounded(
                if (selected) Color.rgb(44, 93, 81) else Color.rgb(27, 39, 47),
                12,
                if (selected) Color.rgb(91, 211, 190) else Color.rgb(54, 70, 79)
            )
            alpha = if (connected) 1f else 0.72f
            isClickable = connected
            isFocusable = connected
            setPadding(dp(5), dp(7), dp(5), dp(7))
        }

    private fun editField(hintText: String, value: String): EditText = EditText(this).apply {
        hint = hintText
        setText(value)
        setTextColor(Color.WHITE)
        setHintTextColor(Color.rgb(111, 130, 141))
        textSize = 14f
        setSingleLine(true)
        setPadding(dp(12), dp(9), dp(12), dp(9))
        background = rounded(Color.rgb(25, 35, 42), 10, Color.rgb(48, 64, 72))
    }

    private fun actionButton(textValue: String, primary: Boolean = false, danger: Boolean = false, compact: Boolean = false): Button =
        Button(this).apply {
            text = textValue
            textSize = if (compact) 10f else 12f
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(when {
                primary -> Color.rgb(10, 22, 24)
                danger -> Color.rgb(255, 153, 145)
                else -> Color.rgb(225, 233, 237)
            })
            background = rounded(
                if (primary) Color.rgb(91, 211, 190) else Color.rgb(31, 43, 51),
                11,
                if (danger) Color.rgb(122, 56, 54) else Color.rgb(51, 68, 77)
            )
            minHeight = dp(if (compact) 38 else 46)
            setPadding(dp(10), dp(3), dp(10), dp(3))
        }

    private fun label(textValue: String, size: Float, color: Int, bold: Boolean): TextView =
        TextView(this).apply {
            text = textValue
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun rounded(color: Int, radius: Int, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
            if (stroke != null) setStroke(dp(1), stroke)
        }

    private fun fullWidth(height: Int = ViewGroup.LayoutParams.WRAP_CONTENT) =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            if (height == ViewGroup.LayoutParams.WRAP_CONTENT) height else dp(height)
        )

    private fun space(height: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(height))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onBackPressed() {
        if (::sessionPanel.isInitialized && sessionPanel.visibility == View.VISIBLE) {
            leaveCurrentSession()
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        if (::engine.isInitialized) engine.leaveSession()
        super.onDestroy()
    }
}
