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
    )
}
