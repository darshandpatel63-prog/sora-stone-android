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
        board(
            "checkers", "Checkers", "ચેકર્સ (ડ્રાફ્ટ્સ)", "Jump, capture and crown your kings", "કૂદો, મારો અને રાજા બનાવો",
            "⚫", 0xC65D4B, 0xFFC9B8, -6f, 196f, 26f, 0x1C0F0C, 0x6B3426, 0x8A5A3C,
            listOf(
                "Pieces move diagonally on the dark squares.",
                "Jump over an enemy piece to capture it; keep jumping if you can.",
                "Reach the far side to become a king.",
                "American 8x8 or International 10x10.",
            ),
            listOf(
                "ગોટી ઘાટા ખાના પર ત્રાંસી ચાલે.",
                "સામેની ગોટી પરથી કૂદીને મારો; બની શકે તો કૂદતા રહો.",
                "સામેના છેડે પહોંચો તો રાજા બને.",
                "American 8x8 અથવા International 10x10.",
            ),
            listOf("Tap your piece, then a glowing square.", "Keep your back row to stop enemy kings."),
            listOf("તમારી ગોટી પર, પછી ચમકતા ખાના પર ટચ કરો.", "સામેના રાજા રોકવા છેલ્લી હાર સાચવો."),
        ),
        board(
            "mancala", "Mancala", "મંકાલા · પલ્લાંકુઝી", "Sow seeds and fill your store", "બીજ વાવો, ભંડાર ભરો",
            "🟤", 0xB5835A, 0xFFDDB0, 9f, 244f, 25f, 0x1E120A, 0x7A4E2A, 0xA9743F,
            listOf(
                "An old family of sowing games from Africa and Asia.",
                "Kalah: sow into your store; landing there gives another turn.",
                "Pallanguzhi: South Indian style with 7 pits and relay sowing.",
                "Collect more seeds than your opponent to win.",
            ),
            listOf(
                "આફ્રિકા અને એશિયાની જૂની બીજ-વાવણી રમતોનો પરિવાર.",
                "Kalah: ભંડારમાં છેલ્લું બીજ પડે તો ફરી વારો.",
                "પલ્લાંકુઝી: દક્ષિણ ભારતની રમત, 7 ખાના અને સળંગ વાવણી.",
                "સામેવાળા કરતાં વધુ બીજ ભેગા કરે તે જીતે.",
            ),
            listOf("Tap one of your pits to sow it.", "Count ahead: where will the last seed land?"),
            listOf("વાવવા તમારા ખાના પર ટચ કરો.", "પહેલાં ગણો: છેલ્લું બીજ ક્યાં પડશે?"),
        ),
        board(
            "sudoku", "Sudoku", "સુડોકુ", "Fill the grid, one number at a time", "ખાનાં ભરો, એક એક અંક",
            "🔢", 0x42A5F5, 0xCFE6FF, -9f, 252f, 24f, 0x0B1630, 0x2E5C9E, 0x23406E,
            listOf(
                "Every row, column and box holds each number once.",
                "4×4, 6×6 or 9×9, easy to expert, always one solution.",
                "Daily puzzle: the same one for everybody that day.",
                "Friends race: same puzzle, first to finish wins.",
            ),
            listOf(
                "દરેક આડી, ઊભી હાર અને બોક્સમાં દરેક અંક એક જ વાર.",
                "4×4, 6×6 કે 9×9, easy થી expert, જવાબ હંમેશા એક જ.",
                "Daily puzzle: તે દિવસે બધા માટે સરખો.",
                "મિત્રો સાથે race: સરખો puzzle, પહેલો પૂરો કરે તે જીતે.",
            ),
            listOf("Tap a square, then a number.", "Notes writes small pencil numbers."),
            listOf("ખાનું ટચ કરો, પછી અંક.", "Notes થી નાના pencil અંક લખાય."),
        ),
        board(
            "wordsearch", "Word Search", "શબ્દ શોધ", "Find hidden words in Gujarati or English", "છુપાયેલા શબ્દો શોધો, ગુજરાતી કે English",
            "🔤", 0x26A69A, 0xB2F5EA, 13f, 300f, 24f, 0x06211F, 0x1F6B60, 0x1C4F47,
            listOf(
                "Find every word on the list inside the grid.",
                "Tap the first letter, then the last letter.",
                "Animals, fruits, cities and tech; 8×8 to 14×14.",
                "Friends race: same grid, first to find all wins.",
            ),
            listOf(
                "યાદીના બધા શબ્દો grid માં શોધો.",
                "પહેલો અક્ષર ટચ કરો, પછી છેલ્લો.",
                "પ્રાણી, ફળ, શહેર, ટેક; 8×8 થી 14×14.",
                "મિત્રો સાથે race: સરખી grid, બધા પહેલો શોધે તે જીતે.",
            ),
            listOf("Easy reads across and down only.", "Hard also runs backwards."),
            listOf("Easy માં શબ્દ ફક્ત આડા અને ઊભા.", "Hard માં ઊલટા પણ."),
        ),
        board(
            "carrom", "Carrom", "કેરમ", "Flick the striker, pot your coins", "સ્ટ્રાઇકર મારો, તમારી કૂકરી પાડો",
            "🎯", 0xC98B4E, 0xFFDDB0, -12f, 336f, 30f, 0x1E120A, 0x7B4A26, 0x5A3620,
            listOf(
                "Flick the striker to drop your coins into the corner pockets.",
                "Pot your own coin and you shoot again.",
                "The queen is worth 3 and must be covered by your coin.",
                "Singles, doubles, freestyle or solo practice.",
            ),
            listOf(
                "સ્ટ્રાઇકર મારીને તમારી કૂકરી ખૂણાના ખાનામાં પાડો.",
                "પોતાની કૂકરી પડે તો ફરી વારો.",
                "રાણીના 3 પોઇન્ટ; પોતાની કૂકરીથી cover કરવી પડે.",
                "Singles, doubles, freestyle કે એકલા practice.",
            ),
            listOf("Slide the striker along the line.", "Pull back anywhere on the board to aim, then let go."),
            listOf("સ્ટ્રાઇકરને લીટી પર સરકાવો.", "બોર્ડ પર પાછળ ખેંચીને નિશાન લો, પછી છોડો."),
        ),
        board(
            "hockey", "Air Hockey", "એર હોકી", "Smash the puck into the goal", "પક ગોલમાં નાખો",
            "🏒", 0x3B82F6, 0xBFE3FF, 10f, 292f, 31f, 0x081426, 0x1E3A8A, 0x142A5C,
            listOf(
                "Drag your mallet and hit the puck into the other goal.",
                "First to 5, 7 or 11 goals wins.",
                "Play the bot at three levels, or two on one phone.",
                "Friends can play from two phones in a room.",
            ),
            listOf(
                "તમારું mallet ખેંચો અને પક સામેના ગોલમાં નાખો.",
                "પહેલા 5, 7 કે 11 ગોલ કરે તે જીતે.",
                "ત્રણ level ના bot સામે, કે એક ફોન પર બે જણ.",
                "Room માં બે ફોનથી મિત્ર સાથે રમો.",
            ),
            listOf("Keep your finger in your own half.", "Hit off the side rails to get past the defence."),
            listOf("આંગળી તમારા અડધા ભાગમાં રાખો.", "બચાવ ભેદવા બાજુની ધાર પર અથડાવીને મારો."),
        ),
        board("pool", "Pool & Snooker", "પૂલ અને સ્નૂકર", "8-Ball, 9-Ball, Snooker", "8-Ball, 9-Ball, સ્નૂકર",
            "🎱", 0xFF0F6E8C.toInt(), 0xFF7CF3C0.toInt(), 0.41f, 2.35f, 32f,
            0xFF052A36.toInt(), 0xFF12624F.toInt(), 0x3A2415,
            listOf("Pot balls with the cue ball; fouls give ball in hand", "8-Ball, 9-Ball, Snooker and Six-red"),
            listOf("Cue ball થી ball pocket કરો; foul થાય તો સામેવાળાને ball in hand", "8-Ball, 9-Ball, Snooker અને Six-red"),
            listOf("Aim on the table, set spin", "Pull the power bar down and let go"),
            listOf("Table પર નિશાન લો, spin સેટ કરો", "Power bar નીચે ખેંચીને છોડો")),
    )
}
