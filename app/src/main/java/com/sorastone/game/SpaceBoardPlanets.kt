package com.sorastone.game

/** Planets of the board games. Add one entry here per new table game. */
fun boardPlanets(moons: (Int, Int) -> List<PlanetMoon>): List<GamePlanet> {
    fun board(
        id: String, nameEn: String, nameGu: String, taglineEn: String, taglineGu: String, icon: String,
        color: Int, accent: Int, incl: Float, node: Float, ramMb: Float,
        skyTop: Int, skyBottom: Int, ground: Int,
        rulesEn: List<String>, rulesGu: List<String>, howEn: List<String>, howGu: List<String>,
    ) = GamePlanet(
        id = id, nameEn = nameEn, nameGu = nameGu, taglineEn = taglineEn, taglineGu = taglineGu,
        icon = icon, color = color, accent = accent, ringColor = accent, hasRing = false,
        inclinationDeg = incl, ascNodeDeg = node,
        loadTier = "LIGHT", loadScore = 12, storageMb = 0.1f, ramMb = ramMb, waterColor = 0x2FA8D8,
        storageNoteEn = "~0.1 MB · Board game", storageNoteGu = "~0.1 MB · બોર્ડ ગેમ",
        category = "Board", skyTop = skyTop, skyBottom = skyBottom, groundColor = ground,
        rulesEn = rulesEn, rulesGu = rulesGu, howEn = howEn, howGu = howGu,
        moons = moons(accent, color),
    )

    return listOf(
        board(
            "gomoku", "Five in a Row", "પાંચ એક હારમાં", "Gomoku strategy on a big grid", "ગોમોકુ: પાંચ ગોટી એક લાઇનમાં",
            "⭕", 0xD9A441, 0xFFE2A8, 7f, 44f, 22f, 0x1B1426, 0x7A5A34, 0xC79A5B,
            listOf(
                "Black moves first; players take turns placing one stone.",
                "Five in a line (across, down or diagonal) wins.",
                "Renju-lite: black may not make two open threes at once.",
                "Swap: after the first stone, player 2 may take black.",
            ),
            listOf(
                "કાળી ગોટી પહેલી; વારાફરતી એક-એક ગોટી મૂકો.",
                "આડી, ઊભી કે ત્રાંસી પાંચ ગોટી એક લાઇનમાં = જીત.",
                "Renju-lite: કાળી ગોટી એક સાથે બે ખુલ્લી ત્રણ ન બનાવી શકે.",
                "Swap: પહેલી ગોટી પછી બીજો ખેલાડી કાળી લઈ શકે.",
            ),
            listOf("Tap a crossing to place a stone.", "Block the opponent's open three before it becomes four."),
            listOf("ગોટી મૂકવા છેદબિંદુ પર ટચ કરો.", "સામેવાળાની ખુલ્લી ત્રણ ચાર બને તે પહેલાં રોકો."),
        ),
        board(
            "dots", "Dots & Boxes", "ટપકાં અને ચોરસ", "Close more boxes than your friends", "વધુ ચોરસ પૂરા કરો",
            "🔲", 0x5AA9E6, 0xC4E4FF, -8f, 96f, 23f, 0x0E1B33, 0x3A5F8A, 0xD8CBB0,
            listOf(
                "Players take turns drawing one line between two dots.",
                "Close the fourth side of a box to own it, then play again.",
                "2 to 4 players. Most boxes wins.",
                "Handicap can give player 1 one or two free points.",
            ),
            listOf(
                "વારાફરતી બે ટપકાં વચ્ચે એક લીટી દોરો.",
                "ચોરસની ચોથી બાજુ પૂરી કરો તો તે તમારું, અને ફરી વારો.",
                "2 થી 4 ખેલાડી. વધુ ચોરસ વાળો જીતે.",
                "Handicap થી ખેલાડી 1 ને 1 કે 2 મફત પોઇન્ટ મળે.",
            ),
            listOf("Tap between two dots to draw.", "Avoid drawing the third side of a box."),
            listOf("લીટી દોરવા બે ટપકાં વચ્ચે ટચ કરો.", "કોઈ ચોરસની ત્રીજી બાજુ દોરવાનું ટાળો."),
        ),
        board(
            "memory", "Memory Match", "યાદશક્તિ જોડી", "Turn cards and remember the pairs", "કાર્ડ ફેરવો, જોડી યાદ રાખો",
            "🧠", 0x9575CD, 0xE1D5FF, 11f, 148f, 24f, 0x1D1035, 0x5B3E8E, 0x3D2E66,
            listOf(
                "Turn over two cards. A matching pair stays open and scores.",
                "After a pair you play again; otherwise the next player does.",
                "Solo, or 2 to 4 players. Most pairs wins.",
            ),
            listOf(
                "બે કાર્ડ ફેરવો. સરખી જોડી ખુલ્લી રહે અને પોઇન્ટ મળે.",
                "જોડી મળે તો ફરી વારો; નહીં તો બીજાનો.",
                "એકલા અથવા 2 થી 4 ખેલાડી. વધુ જોડી વાળો જીતે.",
            ),
            listOf("Tap a card to turn it.", "Study time shows all cards before you begin."),
            listOf("કાર્ડ ફેરવવા ટચ કરો.", "Study time માં શરૂઆત પહેલાં બધા કાર્ડ દેખાય."),
        ),
    )
}
