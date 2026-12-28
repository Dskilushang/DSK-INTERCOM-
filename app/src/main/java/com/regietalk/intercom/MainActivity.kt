package com.regietalk.intercom

import android.Manifest
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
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
    private lateinit var targetList: LinearLayout
    private lateinit var peerList: LinearLayout
    private lateinit var speakerText: TextView
    private lateinit var talkButton: TextView
    private lateinit var sessionTitle: TextView
    private lateinit var crewCount: TextView

    private var myId = "director"
    private var myName = "Régie"
    private var selectedTarget = "*"
    private var connectedPeers: List<CrewIntercomEngine.CrewPeer> = emptyList()

    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        Toast.makeText(
            this,
            if (granted) "Micro autorisé. Maintiens le bouton pour parler." else "L’accès au micro est nécessaire pour l’intercom.",
            Toast.LENGTH_LONG
        ).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(14, 20, 25)
        window.navigationBarColor = Color.rgb(14, 20, 25)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        engine = CrewIntercomEngine(this, object : CrewIntercomEngine.Listener {
            override fun onStatus(message: String) {
                statusText.text = message
            }

            override fun onRoomsChanged(rooms: List<CrewIntercomEngine.FoundRoom>) {
                renderRooms(rooms)
            }

            override fun onPeersChanged(peers: List<CrewIntercomEngine.CrewPeer>) {
                connectedPeers = peers
                renderPeers()
            }

            override fun onSpeakerChanged(speakerId: String?, targetId: String?) {
                renderSpeaker(speakerId, targetId)
            }

            override fun onConnected(sessionName: String, localId: String, isHost: Boolean) {
                myId = localId
                myName = nameField.text.toString().trim().ifBlank { if (isHost) "Régie" else "Caméra" }
                selectedTarget = "*"
                sessionTitle.text = sessionName
                homePanel.visibility = View.GONE
                sessionPanel.visibility = View.VISIBLE
                statusText.text = if (isHost) "Régie prête · partage le même Wi-Fi local ou hotspot" else "Connecté · écoute active, aucun appel à décrocher"
                renderPeers()
                renderSpeaker(null, null)
            }

            override fun onPermissionNeeded() {
                microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
            }
        })
        buildUi()
    }

    private fun buildUi() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.rgb(14, 20, 25))
            isFillViewport = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(24))
        }
        scroll.addView(root)

        val brandRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val mark = TextView(this).apply {
            text = "R"
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(11, 20, 23))
            gravity = Gravity.CENTER
            background = rounded(Color.rgb(100, 226, 208), 12)
        }
        brandRow.addView(mark, LinearLayout.LayoutParams(dp(44), dp(44)))
        val brandText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        brandText.addView(label("RÉGIE TALK", 18f, Color.WHITE, true))
        brandText.addView(label("INTERCOM LOCAL · SANS CRÉDIT", 10f, Color.rgb(145, 163, 173), true))
        brandRow.addView(brandText)
        root.addView(brandRow)
        root.addView(space(18))

        statusText = label("Prêt · crée une régie ou recherche une session locale", 13f, Color.rgb(197, 210, 216), false).apply {
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = rounded(Color.rgb(28, 39, 47), 10)
        }
        root.addView(statusText, fullWidth())
        root.addView(space(16))

        homePanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        homePanel.addView(label("Ton nom dans la régie", 12f, Color.rgb(157, 174, 183), true))
        homePanel.addView(space(6))
        nameField = editField("Ex. Régie ou Caméra 1", "Régie")
        homePanel.addView(nameField, fullWidth())
        homePanel.addView(space(12))
        homePanel.addView(label("Nom de la session", 12f, Color.rgb(157, 174, 183), true))
        homePanel.addView(space(6))
        sessionField = editField("Ex. Tournage Spot Pub", "Régie du tournage")
        homePanel.addView(sessionField, fullWidth())
        homePanel.addView(space(14))

        val hostButton = actionButton("CRÉER UNE RÉGIE", primary = true)
        hostButton.setOnClickListener {
            val name = nameField.text.toString().trim().ifBlank { "Régie" }
            val session = sessionField.text.toString().trim().ifBlank { "Régie locale" }
            engine.hostSession(name, session)
        }
        homePanel.addView(hostButton, fullWidth(54))
        homePanel.addView(space(9))
        val searchButton = actionButton("RECHERCHER UNE RÉGIE LOCALE")
        searchButton.setOnClickListener { engine.startDiscovery() }
        homePanel.addView(searchButton, fullWidth(48))
        homePanel.addView(space(8))
        homePanel.addView(label("Mode hors ligne : les téléphones doivent être sur le même Wi-Fi local ou hotspot. Internet et forfait mobile ne sont pas utilisés par l’intercom.", 11f, Color.rgb(133, 153, 163), false))
        homePanel.addView(space(15))
        homePanel.addView(label("RÉGIES DÉTECTÉES", 10f, Color.rgb(145, 163, 173), true))
        homePanel.addView(space(6))
        roomList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        homePanel.addView(roomList, fullWidth())
        root.addView(homePanel)

        sessionPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        sessionPanel.addView(label("SESSION CONNECTÉE", 10f, Color.rgb(145, 163, 173), true))
        sessionPanel.addView(space(4))
        sessionTitle = label("Régie", 22f, Color.WHITE, true)
        sessionPanel.addView(sessionTitle)
        sessionPanel.addView(space(5))
        crewCount = label("1 / 6 personnes", 11f, Color.rgb(157, 174, 183), false)
        sessionPanel.addView(crewCount)
        sessionPanel.addView(space(15))

        sessionPanel.addView(label("QUI EST DANS LA RÉGIE", 10f, Color.rgb(145, 163, 173), true))
        sessionPanel.addView(space(7))
        peerList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Color.rgb(24, 33, 40), 10)
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        sessionPanel.addView(peerList, fullWidth())
        sessionPanel.addView(space(16))

        sessionPanel.addView(label("DESTINATAIRE", 10f, Color.rgb(145, 163, 173), true))
        sessionPanel.addView(space(7))
        targetList = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val targetScroller = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(targetList)
        }
        sessionPanel.addView(targetScroller, fullWidth(48))
        sessionPanel.addView(space(14))

        speakerText = label("Canal libre · écoute active", 13f, Color.rgb(197, 210, 216), true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        sessionPanel.addView(speakerText, fullWidth())
        sessionPanel.addView(space(10))

        talkButton = TextView(this).apply {
            text = "MAINTENIR\nPOUR PARLER"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(10, 22, 24))
            gravity = Gravity.CENTER
            background = rounded(Color.rgb(100, 226, 208), 28)
            elevation = dp(4).toFloat()
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                        view.isPressed = true
                        engine.startTalking(selectedTarget)
                        talkButton.text = "TU PARLES…\nRELÂCHE POUR FINIR"
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        view.isPressed = false
                        engine.stopTalking()
                        talkButton.text = "MAINTENIR\nPOUR PARLER"
                        true
                    }
                    else -> true
                }
            }
        }
        val talkHolder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        talkHolder.addView(talkButton, LinearLayout.LayoutParams(dp(250), dp(106)))
        sessionPanel.addView(talkHolder, fullWidth())
        sessionPanel.addView(space(8))
        sessionPanel.addView(label("La réception est automatique. Pour répondre, maintiens le bouton comme un talkie-walkie; aucun appel à décrocher.", 11f, Color.rgb(133, 153, 163), false).apply { gravity = Gravity.CENTER })
        sessionPanel.addView(space(18))

        val leaveButton = actionButton("QUITTER LA RÉGIE", danger = true)
        leaveButton.setOnClickListener {
            engine.leaveSession()
            sessionPanel.visibility = View.GONE
            homePanel.visibility = View.VISIBLE
            roomList.removeAllViews()
            statusText.text = "Déconnecté · aucune communication téléphonique utilisée"
        }
        sessionPanel.addView(leaveButton, fullWidth(46))
        root.addView(sessionPanel)

        setContentView(scroll)
    }

    private fun renderRooms(rooms: List<CrewIntercomEngine.FoundRoom>) {
        roomList.removeAllViews()
        if (rooms.isEmpty()) {
            roomList.addView(label("Aucune session détectée pour le moment.", 11f, Color.rgb(133, 153, 163), false).apply {
                setPadding(dp(8), dp(10), dp(8), dp(10))
            })
            return
        }
        rooms.forEach { room ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(8), dp(8))
                background = rounded(Color.rgb(24, 33, 40), 10)
            }
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            info.addView(label(room.sessionName, 14f, Color.WHITE, true))
            info.addView(label("Hôte : ${room.hostName}", 10f, Color.rgb(145, 163, 173), false))
            row.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val join = actionButton("REJOINDRE", primary = true, compact = true)
            join.setOnClickListener {
                val name = nameField.text.toString().trim().ifBlank { "Caméra" }
                engine.joinRoom(room, name)
            }
            row.addView(join, LinearLayout.LayoutParams(dp(96), dp(40)))
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            params.bottomMargin = dp(7)
            roomList.addView(row, params)
        }
    }

    private fun renderPeers() {
        if (!::peerList.isInitialized) return
        peerList.removeAllViews()
        val peers = connectedPeers
        if (selectedTarget != "*" && peers.none { it.id == selectedTarget }) selectedTarget = "*"
        crewCount.text = "${peers.size} / 6 personnes connectées"
        if (peers.isEmpty()) {
            peerList.addView(label("En attente des caméramans…", 11f, Color.rgb(133, 153, 163), false).apply {
                setPadding(dp(4), dp(8), dp(4), dp(8))
            })
        } else {
            peers.forEach { peer ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4), dp(8), dp(4), dp(8))
                }
                val role = if (peer.isDirector) "RÉGIE" else "CAMÉRA"
                row.addView(label(role, 9f, Color.rgb(100, 226, 208), true), LinearLayout.LayoutParams(dp(62), ViewGroup.LayoutParams.WRAP_CONTENT))
                row.addView(label(peer.name, 13f, Color.WHITE, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(label(if (peer.id == myId) "TOI" else "CONNECTÉ", 9f, Color.rgb(145, 163, 173), false))
                peerList.addView(row, fullWidth())
            }
        }
        renderTargets(peers)
    }

    private fun renderTargets(peers: List<CrewIntercomEngine.CrewPeer>) {
        targetList.removeAllViews()
        val destinations = mutableListOf(Pair("*", "TOUS"))
        destinations.addAll(peers.filter { it.id != myId }.map { it.id to it.name.take(10).uppercase() })
        destinations.forEachIndexed { index, (id, title) ->
            val button = actionButton(title, primary = id == selectedTarget, compact = true)
            button.setOnClickListener {
                selectedTarget = id
                renderTargets(connectedPeers)
            }
            val params = LinearLayout.LayoutParams(dp(92), dp(42))
            if (index > 0) params.leftMargin = dp(5)
            targetList.addView(button, params)
        }
    }

    private fun renderSpeaker(speakerId: String?, targetId: String?) {
        if (!::speakerText.isInitialized) return
        if (speakerId.isNullOrBlank()) {
            speakerText.text = "Canal libre · écoute active"
            speakerText.setTextColor(Color.rgb(197, 210, 216))
            return
        }
        val speakerName = connectedPeers.firstOrNull { it.id == speakerId }?.name ?: if (speakerId == myId) myName else "Un membre"
        val destination = if (targetId == "*") "tout le monde" else connectedPeers.firstOrNull { it.id == targetId }?.name ?: if (targetId == myId) myName else "la régie"
        speakerText.text = if (speakerId == myId) "TU PARLES À $destination" else "$speakerName parle à $destination"
        speakerText.setTextColor(Color.rgb(100, 226, 208))
    }

    private fun editField(hintText: String, value: String): EditText = EditText(this).apply {
        hint = hintText
        setText(value)
        setTextColor(Color.WHITE)
        setHintTextColor(Color.rgb(111, 130, 141))
        textSize = 14f
        setSingleLine(true)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = rounded(Color.rgb(25, 35, 42), 9, Color.rgb(48, 64, 72))
    }

    private fun actionButton(textValue: String, primary: Boolean = false, danger: Boolean = false, compact: Boolean = false): Button = Button(this).apply {
        text = textValue
        textSize = if (compact) 10f else 12f
        isAllCaps = false
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(when {
            primary -> Color.rgb(10, 22, 24)
            danger -> Color.rgb(255, 132, 119)
            else -> Color.rgb(225, 233, 237)
        })
        background = rounded(
            when {
                primary -> Color.rgb(100, 226, 208)
                else -> Color.rgb(31, 43, 51)
            },
            10,
            if (danger) Color.rgb(122, 56, 54) else Color.rgb(51, 68, 77)
        )
        minHeight = dp(if (compact) 38 else 46)
        setPadding(dp(10), dp(3), dp(10), dp(3))
    }

    private fun label(textValue: String, size: Float, color: Int, bold: Boolean): TextView = TextView(this).apply {
        text = textValue
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun rounded(color: Int, radius: Int, stroke: Int? = null): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun fullWidth(height: Int = ViewGroup.LayoutParams.WRAP_CONTENT) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, if (height == ViewGroup.LayoutParams.WRAP_CONTENT) height else dp(height))

    private fun space(height: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(height))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onBackPressed() {
        if (::sessionPanel.isInitialized && sessionPanel.visibility == View.VISIBLE) {
            engine.leaveSession()
            sessionPanel.visibility = View.GONE
            homePanel.visibility = View.VISIBLE
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        if (::engine.isInitialized) engine.leaveSession()
        super.onDestroy()
    }
}
