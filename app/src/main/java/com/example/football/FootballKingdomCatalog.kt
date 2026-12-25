package com.example.football

/**
 * Curated training library, badges, unlockable titles, quiz bank, and daily challenge rotation
 * for Neon Football Kingdom.
 */
object FootballKingdomCatalog {

    val skills: List<FootballSkill> = listOf(
        // Ball Mastery
        FootballSkill(
            id = "bm_sole_rolls",
            name = "Quick Sole Rolls",
            path = ProgressionPath.BALL_MASTERY,
            difficulty = SkillDifficulty.FOUNDATION,
            xpReward = 60,
            durationMinutes = 8,
            summary = "Glide the ball side to side with the sole to stay composed in crowded areas.",
            steps = listOf(
                "Set two cones roughly one stride apart.",
                "Roll the ball gently across your body using the underside of your right foot.",
                "Stop and reverse immediately with the left sole.",
                "Lift your eyes every third touch to scan ahead."
            ),
            coachingCue = "Keep your knees bent and weight on the balls of your feet."
        ),
        FootballSkill(
            id = "bm_inside_taps",
            name = "Rapid Inside Taps",
            path = ProgressionPath.BALL_MASTERY,
            difficulty = SkillDifficulty.FOUNDATION,
            xpReward = 65,
            durationMinutes = 10,
            summary = "Build rhythm and bilateral foot speed with cushioned touches between both arches.",
            steps = listOf(
                "Stand balanced with the ball directly underneath your center.",
                "Tap softly between the inside of your left and right feet.",
                "Work for 45 seconds steady, then rest 20 seconds for four sets.",
                "On the final set, weave slowly forward and back across five yards."
            ),
            coachingCue = "Cushion every tap so the ball never drifts beyond arm's reach."
        ),
        FootballSkill(
            id = "bm_wall_cushion",
            name = "Wall Pass & Open Cushion",
            path = ProgressionPath.BALL_MASTERY,
            difficulty = SkillDifficulty.INTERMEDIATE,
            xpReward = 85,
            durationMinutes = 12,
            summary = "Receive crisp rebounds on the half-turn to accelerate straight into space.",
            steps = listOf(
                "Pass firmly against a rebound wall from six paces away.",
                "Angle your hips sideways as the ball approaches.",
                "Absorb pace with your far foot and nudge into open grass.",
                "Alternate left and right feet for twenty clean receptions."
            ),
            coachingCue = "Let the ball travel across your body before stepping away."
        ),

        // Dribble King
        FootballSkill(
            id = "dk_drop_shoulder",
            name = "Drop-Shoulder Burst",
            path = ProgressionPath.DRIBBLE_KING,
            difficulty = SkillDifficulty.FOUNDATION,
            xpReward = 70,
            durationMinutes = 10,
            summary = "Shift defender balance with your upper body before accelerating past them.",
            steps = listOf(
                "Approach a cone marker at controlled jogging tempo.",
                "Plant your lead foot wide and lean your shoulder toward the decoy side.",
                "Push forward with the outside laces of your opposite foot.",
                "Sprint through three yards of daylight to seal the move."
            ),
            coachingCue = "Sell the lean early; explode low out of the exit step."
        ),
        FootballSkill(
            id = "dk_stepover_exit",
            name = "Single Step-Over Drive",
            path = ProgressionPath.DRIBBLE_KING,
            difficulty = SkillDifficulty.INTERMEDIATE,
            xpReward = 90,
            durationMinutes = 12,
            summary = "Circle around the ball quickly to freeze a marker and attack the open lane.",
            steps = listOf(
                "Carry forward with small touches on the outside laces.",
                "Sweep one foot tightly around the front of the ball from inside to out.",
                "Drop your opposite hip and accelerate past the defender's planted side.",
                "Perform eight reps leading with each leg."
            ),
            coachingCue = "Time the sweep two strides away rather than right on top of the cone."
        ),
        FootballSkill(
            id = "dk_outside_cut",
            name = "Outside-Foot Cut & Shield",
            path = ProgressionPath.DRIBBLE_KING,
            difficulty = SkillDifficulty.ADVANCED,
            xpReward = 110,
            durationMinutes = 14,
            summary = "Change direction abruptly while keeping your frame between marker and ball.",
            steps = listOf(
                "Drive across the lane toward an angled cone gate.",
                "Hook sharply back using the outer edge of your front foot.",
                "Widen your guard arm slightly to feel contact without grabbing.",
                "Take two fast separation touches into the opposite gate."
            ),
            coachingCue = "Sink your center of gravity before hooking the turn."
        ),

        // Goal Machine
        FootballSkill(
            id = "gm_low_corner",
            name = "Placed Low Corner Finish",
            path = ProgressionPath.GOAL_MACHINE,
            difficulty = SkillDifficulty.FOUNDATION,
            xpReward = 75,
            durationMinutes = 12,
            summary = "Strike cleanly with the inside arch to guide shots accurately inside the post.",
            steps = listOf(
                "Set the ball at the edge of the penalty area facing two corner targets.",
                "Plant your standing foot pointing straight toward the chosen corner.",
                "Open your ankle and glide through the midline of the ball.",
                "Track how many of twelve shots hit within one yard of the post."
            ),
            coachingCue = "Calm head over the ball beats raw power every time."
        ),
        FootballSkill(
            id = "gm_touch_strike",
            name = "Prep Touch & Laces Drive",
            path = ProgressionPath.GOAL_MACHINE,
            difficulty = SkillDifficulty.INTERMEDIATE,
            xpReward = 95,
            durationMinutes = 15,
            summary = "Create a clean shooting angle in one touch and strike firmly through the laces.",
            steps = listOf(
                "Toss or rebound a pass toward yourself near the box arc.",
                "Push the prep touch diagonally ahead onto your striking stride.",
                "Lock your ankle down and connect solidly across your shoelaces.",
                "Land smoothly on your kicking foot to carry momentum straight."
            ),
            coachingCue = "Keep your chest steady over impact so the ball stays flat."
        ),
        FootballSkill(
            id = "gm_angled_cutback",
            name = "Near-Post One-Time Finish",
            path = ProgressionPath.GOAL_MACHINE,
            difficulty = SkillDifficulty.ELITE,
            xpReward = 125,
            durationMinutes = 15,
            summary = "Redirect rolling angled passes toward goal before defenders recover.",
            steps = listOf(
                "Time a curved run across the penalty spot as the pass rolls in.",
                "Keep your eyes locked on the arriving bounce and surface.",
                "Meet the ball crisply with a controlled side-foot redirect.",
                "Complete five clean one-touch finishes from both flanks."
            ),
            coachingCue = "Aim back where the ball came from when keepers drift wide."
        ),

        // Football Genius
        FootballSkill(
            id = "fg_scan_habit",
            name = "Pre-Reception Scanning",
            path = ProgressionPath.FOOTBALL_GENIUS,
            difficulty = SkillDifficulty.FOUNDATION,
            xpReward = 70,
            durationMinutes = 10,
            summary = "Check pressure and teammates over both shoulders before the pass arrives.",
            steps = listOf(
                "Have a partner call a color or show fingers behind you before passing.",
                "Peek over both shoulders twice while the ball travels in.",
                "Call out the visual cue aloud before taking your first touch.",
                "Play your return pass forward into the open side."
            ),
            coachingCue = "Look when the ball is moving, not after it stops at your feet."
        ),
        FootballSkill(
            id = "fg_triangle_angles",
            name = "Support Triangle Movement",
            path = ProgressionPath.FOOTBALL_GENIUS,
            difficulty = SkillDifficulty.INTERMEDIATE,
            xpReward = 90,
            durationMinutes = 12,
            summary = "Maintain open diagonal passing lanes so teammates always have two outlets.",
            steps = listOf(
                "Arrange three cones into a broad ten-yard triangle.",
                "Whenever the ball shifts, step two yards off the defender's shadow.",
                "Keep your body angled to see both the carrier and the far side.",
                "Repeat three minutes per side focusing on clean spacing."
            ),
            coachingCue = "Never stand flat on the exact same line as your teammate."
        ),
        FootballSkill(
            id = "fg_press_trap",
            name = "Touchline Pressing Cue",
            path = ProgressionPath.FOOTBALL_GENIUS,
            difficulty = SkillDifficulty.ADVANCED,
            xpReward = 115,
            durationMinutes = 12,
            summary = "Curve your defensive sprint to shut down the middle and steer play wide.",
            steps = listOf(
                "Approach the target cone from a slightly curved arc instead of straight on.",
                "Position yourself so your cover shadow blocks the central lane.",
                "Slow down into balanced shuffling strides two yards from the marker.",
                "Practice stepping briskly when a simulated heavy touch occurs."
            ),
            coachingCue = "Run curved to close inside lanes; stay patient on arrival."
        ),

        // Football King
        FootballSkill(
            id = "fk_tempo_combo",
            name = "Royal Tempo Circuit",
            path = ProgressionPath.FOOTBALL_KING,
            difficulty = SkillDifficulty.ADVANCED,
            xpReward = 120,
            durationMinutes = 16,
            summary = "Blend tight control, directional burst, and calm placement under fatigue.",
            steps = listOf(
                "Perform ten quick sole rolls in the starting box.",
                "Drop-shoulder past the mid cone and sprint to the shooting gate.",
                "Pick out either bottom corner with a calm side-foot strike.",
                "Jog back to recover breathing and finish four full circuits."
            ),
            coachingCue = "Stay smooth when your heart rate climbs."
        ),
        FootballSkill(
            id = "fk_weak_foot_chain",
            name = "Two-Footed Command Set",
            path = ProgressionPath.FOOTBALL_KING,
            difficulty = SkillDifficulty.ADVANCED,
            xpReward = 115,
            durationMinutes = 14,
            summary = "Use your non-dominant side for reception, escape, and clean distribution.",
            steps = listOf(
                "Receive strictly on your weaker foot for three straight minutes.",
                "Alternate outside cut and inside push past two cones.",
                "Deliver ten crisp fifteen-yard ground passes at a target gate.",
                "Note your cleanest rep and repeat to lock the feeling."
            ),
            coachingCue = "Mirror the exact plant-foot placement from your strong side."
        ),
        FootballSkill(
            id = "fk_clutch_review",
            name = "Match Leadership Plan",
            path = ProgressionPath.FOOTBALL_KING,
            difficulty = SkillDifficulty.ELITE,
            xpReward = 135,
            durationMinutes = 10,
            summary = "Set vocal cues, corner roles, and composure resets for decisive moments.",
            steps = listOf(
                "Write three concise on-field phrases for transition warnings.",
                "Pick one calm breathing cue for restarts after mistakes.",
                "Review how you organize teammates defending wide crosses.",
                "Track one measurable goal for your next live match."
            ),
            coachingCue = "Clear, encouraging calls settle nervous teammates fastest."
        )
    )

    private val dailyPool: List<Triple<String, String, ProgressionPath>> = listOf(
        Triple("100 Clean Sole Taps", "Log 100 controlled sole taps without losing your line.", ProgressionPath.BALL_MASTERY),
        Triple("Weaker-Foot Gate Passes", "Thread 15 crisp passes through a narrow cone gate with your weaker foot.", ProgressionPath.BALL_MASTERY),
        Triple("Double-Feint Escape", "Complete 8 drop-shoulder bursts past a marker on each side.", ProgressionPath.DRIBBLE_KING),
        Triple("Tight-Box Weave", "Weave smoothly through five tight cones without clipping a marker.", ProgressionPath.DRIBBLE_KING),
        Triple("Corner Target Finishing", "Hit 6 low placed finishes inside either bottom corner.", ProgressionPath.GOAL_MACHINE),
        Triple("First-Time Rebound Shot", "Deliver 8 clean prep-touch drives from edge of the arc.", ProgressionPath.GOAL_MACHINE),
        Triple("Shoulder Scan Drill", "Practice checking over both shoulders before 12 receptions.", ProgressionPath.FOOTBALL_GENIUS),
        Triple("Quiz IQ Sprint", "Complete one football quiz session to sharpen tactical recall.", ProgressionPath.FOOTBALL_GENIUS),
        Triple("Full Kingdom Circuit", "Finish any two drills back-to-back with steady pacing.", ProgressionPath.FOOTBALL_KING)
    )

    fun dailyChallengesForDate(dateIso: String): List<DailyChallenge> {
        val seed = dateIso.fold(17) { acc, ch -> acc * 31 + ch.code }.let { kotlin.math.abs(it) }
        val chosen = listOf(0, 3, 6).mapIndexed { slot, offset ->
            val index = (seed + offset) % dailyPool.size
            val item = dailyPool[index]
            DailyChallenge(
                id = "daily_${slot}_$index",
                dateIso = dateIso,
                title = item.first,
                description = item.second,
                path = item.third,
                xpReward = 90 + (slot * 25),
                targetLabel = when (slot) {
                    0 -> "10 min"
                    1 -> "12 min"
                    else -> "Bonus"
                }
            )
        }
        return chosen
    }

    val badgeDefinitions: List<Triple<String, String, String>> = listOf(
        Triple("first_session", "First Touch", "Log your first training drill"),
        Triple("five_sessions", "Pitch Regular", "Complete 5 training sessions"),
        Triple("fifteen_sessions", "Relentless Engine", "Complete 15 training sessions"),
        Triple("streak_three", "Hot Streak", "Train 3 days in a row"),
        Triple("streak_seven", "Iron Week", "Maintain a 7-day streak"),
        Triple("quiz_first", "Tactics Student", "Finish your first football quiz"),
        Triple("quiz_ace", "Pitch Scholar", "Score 80% or higher on a quiz"),
        Triple("path_mastery", "Touch Artisan", "Reach 250 XP in Ball Mastery"),
        Triple("path_dribble", "Ankle Breaker", "Reach 250 XP in Dribble King"),
        Triple("path_goal", "Clinical Striker", "Reach 250 XP in Goal Machine"),
        Triple("path_genius", "Tactical Mind", "Reach 250 XP in Football Genius"),
        Triple("rank_king", "Crown Bearer", "Reach the Football King rank")
    )

    val titleDefinitions: List<Triple<String, String, String>> = listOf(
        Triple("title_challenger", "Pitch Challenger", "Unlocked by default"),
        Triple("title_technician", "Ball Technician", "Log 3 training sessions"),
        Triple("title_tactician", "Touchline Tactician", "Finish a quiz at 70%+"),
        Triple("title_finisher", "Box Predator", "Earn 250 XP in Goal Machine"),
        Triple("title_maestro", "Kingdom Maestro", "Reach Elite rank (1,800 XP)"),
        Triple("title_monarch", "Neon Football King", "Reach Football King rank")
    )

    fun questionsForQuiz(difficulty: QuizDifficulty): List<QuizQuestion> =
        quizQuestions.filter { difficulty == QuizDifficulty.MIXED || it.difficulty == difficulty }
            .shuffled().take(5)

    val quizQuestions: List<QuizQuestion> = listOf(
        QuizQuestion(
            id = "q_offside",
            difficulty = QuizDifficulty.ADVANCED,
            category = "Rules",
            prompt = "When is an attacking player judged to be in an offside position?",
            options = listOf(
                "When they touch the ball inside the penalty box",
                "At the moment a teammate plays the ball forward while nearer the goal line than both the ball and second-last opponent",
                "Whenever they run faster than the nearest defender",
                "On every throw-in inside the attacking half"
            ),
            correctIndex = 1,
            explanation = "Offside position is judged when the teammate plays the ball, and cannot occur directly from a throw-in, corner kick, or goal kick."
        ),
        QuizQuestion(
            id = "q_scanning",
            category = "Tactics",
            prompt = "When is the ideal time for a midfielder to scan over their shoulder?",
            options = listOf(
                "After already trapping the ball under foot",
                "While the ball is traveling toward them from a teammate",
                "Only when the referee blows the whistle",
                "Right after losing possession"
            ),
            correctIndex = 1,
            explanation = "Checking space while the pass is in flight lets you decide your first touch before pressure arrives."
        ),
        QuizQuestion(
            id = "q_throwin",
            category = "Rules",
            prompt = "Can a player score a goal directly from their own throw-in?",
            options = listOf(
                "Yes, if no one touches it",
                "Only during extra time",
                "No, a goal kick is awarded instead",
                "Yes, if taken from inside the final third"
            ),
            correctIndex = 2,
            explanation = "Under standard football laws, a goal cannot be scored straight from a throw-in without another player touching it."
        ),
        QuizQuestion(
            id = "q_plant_foot",
            category = "Technique",
            prompt = "Where should your standing foot generally point on a placed inside-foot finish?",
            options = listOf(
                "Straight back behind the ball",
                "Toward the exact corner you are targeting",
                "Away from the goalpost by 90 degrees",
                "Directly at the opposing keeper"
            ),
            correctIndex = 1,
            explanation = "Aiming your plant foot toward the target aligns your hips and swing path naturally."
        ),
        QuizQuestion(
            id = "q_cover_shadow",
            difficulty = QuizDifficulty.ADVANCED,
            category = "Tactics",
            prompt = "What does a 'cover shadow' achieve when pressing an opponent?",
            options = listOf(
                "It blocks a passing lane behind you while approaching the ball carrier",
                "It forces your goalkeeper to stay near the line",
                "It keeps all defenders inside the penalty spot",
                "It replaces communication between teammates"
            ),
            correctIndex = 0,
            explanation = "A curved pressing run uses the space directly behind you to discourage forward passes inside."
        ),
        QuizQuestion(
            id = "q_backpass",
            difficulty = QuizDifficulty.ADVANCED,
            category = "Rules",
            prompt = "What happens if a goalkeeper picks up a deliberate foot pass back from a teammate?",
            options = listOf(
                "A penalty kick is awarded",
                "Play continues normally",
                "An indirect free kick is awarded to the opponent",
                "A corner kick is given"
            ),
            correctIndex = 2,
            explanation = "Deliberately handling a back-pass from a teammate's foot results in an indirect free kick."
        ),
        QuizQuestion(
            id = "q_body_shape",
            category = "Technique",
            prompt = "Why receive a pass with an open half-turn stance?",
            options = listOf(
                "To make every pass go backward",
                "To see more of the pitch and play forward quickly",
                "To avoid using your feet",
                "To stand flat with the touchline"
            ),
            correctIndex = 1,
            explanation = "An open body shape expands your field of vision so your first touch can progress upfield."
        ),
        QuizQuestion(
            id = "q_transition",
            difficulty = QuizDifficulty.ADVANCED,
            category = "Tactics",
            prompt = "What is the main advantage of counter-pressing immediately after losing possession?",
            options = listOf(
                "It lets opponents organize comfortably",
                "It wins the ball high while the opponent is still unfocused",
                "It slows down your own midfield runners",
                "It guarantees a throw-in"
            ),
            correctIndex = 1,
            explanation = "Winning possession back right after a turnover creates fast chances against unsettled defenders."
        ),
        QuizQuestion(
            id = "q_low_cross",
            category = "Finishing",
            prompt = "Why are low cut-back passes near the penalty spot often effective?",
            options = listOf(
                "Goalkeepers never defend the near post",
                "Defenders are usually facing their own goal while attackers arrive facing forward",
                "They always bounce over the crossbar",
                "They count as two goals"
            ),
            correctIndex = 1,
            explanation = "Arriving attackers can strike cleanly on balance while retreating defenders turn awkwardly."
        ),
        QuizQuestion(
            id = "q_penalty_rebound",
            difficulty = QuizDifficulty.ADVANCED,
            category = "Rules",
            prompt = "Can a penalty taker tap the ball again if it hits the goalpost directly without anyone else touching it?",
            options = listOf(
                "Yes, unlimited retries",
                "Only with their weaker foot",
                "No, the ball must touch another player first",
                "Yes, if the referee nods"
            ),
            correctIndex = 2,
            explanation = "A player cannot double-touch a penalty kick straight off the post or crossbar before another player intervenes."
        )
    )
}
