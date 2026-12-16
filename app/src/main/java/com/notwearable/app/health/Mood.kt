package com.notwearable.app.health

/*
 * The mood check-in. An entry is a [WellEntry] of kind [WellKind.MOOD], so it waits for the
 * iPhone, is confirmed and can be undone like the others. Mood is private: never write it to logs.
 */

/** How someone feels, from 1 to 5. The values are part of the messages to the iPhone. */
enum class Mood(val value: Int, val title: String) {
    AWFUL(1, "Awful"),
    BAD(2, "Bad"),
    OKAY(3, "Okay"),
    GOOD(4, "Good"),
    GREAT(5, "Great")
}

/** What it has to do with, if the user wants to say. The codes are part of the messages too. */
enum class MoodReason(val code: String, val title: String) {
    TASKS("tasks", "Tasks"),
    FAMILY("family", "Family"),
    FRIENDS("friends", "Friends"),
    HEALTH("health", "Health"),
    FITNESS("fitness", "Fitness"),
    MONEY("money", "Money"),
    WEATHER("weather", "Weather");

    companion object {
        fun of(code: String?): MoodReason? = entries.find { it.code == code }
    }
}
