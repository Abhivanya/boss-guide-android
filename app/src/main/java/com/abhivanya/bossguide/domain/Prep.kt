package com.abhivanya.bossguide.domain

import kotlinx.serialization.Serializable

/*
 * Ported from boss-guide/server/src/domain/prep.ts and prepBanks.ts: the shape of an interview
 * guide, which sections a job needs, and the built-in question banks used when AI is off.
 */

val PREP_TONES = listOf("waiting", "active", "good")

@Serializable
data class PrepRound(val name: String = "", val focus: String = "", val tip: String = "")

@Serializable
data class PrepItem(
    val id: String = "",
    val kind: String = "qa",
    val question: String = "",
    val answer: String = "",
    val why: String = "",
    val difficulty: String? = null,
    val topics: List<String> = emptyList(),
    val approach: String = "",
    val code: String = "",
    val practiced: Boolean = false,
)

@Serializable
data class PrepSection(
    val id: String = "",
    val title: String = "",
    val included: Boolean = true,
    val reason: String = "",
    val items: List<PrepItem> = emptyList(),
)

@Serializable
data class PrepBrief(
    val company: String = "",
    val role: String = "",
    val stack: List<String> = emptyList(),
    val rounds: List<PrepRound> = emptyList(),
    val whatTheyLookFor: List<String> = emptyList(),
    val studyFocus: List<String> = emptyList(),
    val wantsDsa: Boolean = false,
    val wantsSystemDesign: Boolean = false,
    val wantsFrontend: Boolean = false,
    val wantsBackend: Boolean = false,
)

@Serializable
data class PrepFit(val matching: List<String> = emptyList(), val missing: List<String> = emptyList(), val howToTalk: List<String> = emptyList())

@Serializable
data class PrepDay(val day: String = "", val tasks: List<String> = emptyList())

@Serializable
data class PrepGuide(
    val brief: PrepBrief = PrepBrief(),
    val fit: PrepFit = PrepFit(),
    val sections: List<PrepSection> = emptyList(),
    val plan: List<PrepDay> = emptyList(),
) {
    /** Fills blank ids so practised marks stick, and drops empty questions. */
    fun normalized(): PrepGuide = copy(sections = sections.map { section ->
        section.copy(items = section.items.filter { it.question.isNotBlank() }.mapIndexed { index, item ->
            item.copy(id = item.id.ifBlank { "${section.id}-${index + 1}" }, kind = item.kind.takeIf { it in listOf("qa", "dsa", "topic") } ?: "qa")
        })
    })

    fun withPracticed(id: String, practiced: Boolean): PrepGuide = copy(sections = sections.map { section ->
        section.copy(items = section.items.map { if (it.id == id) it.copy(practiced = practiced) else it })
    })
}

@Serializable
data class StoredGuide(val source: String = "local", val guide: PrepGuide = PrepGuide())

data class DetectedPrep(
    val stacks: List<String>,
    val wantsFrontend: Boolean,
    val wantsBackend: Boolean,
    val wantsDsa: Boolean,
    val wantsSystemDesign: Boolean,
)

private fun rx(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

private val FRONTEND = rx("\\b(frontend|front-end|front end|react|next\\.?js|vue|angular|svelte|css|html5?|dom|redux|tailwind|ui engineer|web designer|javascript|typescript)\\b")
private val BACKEND = rx("\\b(backend|back-end|back end|node\\.?js|express|nest\\.?js|django|flask|fastapi|spring|java\\b|golang|postgres|postgresql|mysql|mongodb|redis|kafka|graphql|rest api|microservic|api engineer)\\b")
private val FULLSTACK = rx("\\b(full[\\s-]?stack|mern|mean)\\b")
private val MOBILE = rx("\\b(android|ios|react native|flutter|kotlin|swift)\\b")
private val DATA = rx("\\b(data engineer|data scientist|machine learning|ml engineer|analytics)\\b")
private val DSA_JD = rx("\\b(dsa|data structures?|algorithms?|leetcode|coding round|problem[\\s-]?solving|competitive programming|hackerrank)\\b")
private val NO_DSA = rx("\\b(no|without|not a|does not have|do not have|won't have|will not have) (a )?(leetcode|coding round|dsa|data structures?)\\b")
private val SKIP_DSA = rx("\\b(product designer|ui/ux|ux designer|graphic designer|sales|account executive|content writer|copywriter|recruiter|human resources|\\bhr\\b|marketing|seo|social media|accountant|finance associate|legal counsel)\\b")
private val SENIOR = rx("\\b(senior|staff|principal|lead|architect|sde[\\s-]?[23]|sde[\\s-]?i{2,}|sde[\\s-]?ii)\\b")
private val SDE = rx("\\b(sde|software engineer|software developer|backend engineer|frontend engineer|full[\\s-]?stack)\\b")

private val DSA_COMPANIES = listOf(
    "google", "amazon", "meta", "facebook", "microsoft", "apple", "netflix", "uber", "airbnb",
    "atlassian", "adobe", "oracle", "nvidia", "salesforce", "bloomberg", "linkedin", "stripe",
    "databricks", "palantir", "goldman", "goldman sachs", "jane street", "two sigma",
    "flipkart", "swiggy", "zomato", "paytm", "razorpay", "phonepe", "cred", "meesho",
    "walmart", "cisco", "intel", "samsung", "intuit", "servicenow", "snowflake",
)

fun detectPrep(company: String, role: String, jd: String): DetectedPrep {
    val hay = "$company\n$role\n$jd"
    val skipDsa = SKIP_DSA.containsMatchIn(role)
    val fullstack = FULLSTACK.containsMatchIn(hay)
    val frontendHint = FRONTEND.containsMatchIn(hay)
    val backendHint = BACKEND.containsMatchIn(hay)
    val genericSwe = SDE.containsMatchIn(role) && !frontendHint && !backendHint && !skipDsa && !MOBILE.containsMatchIn(role) && !DATA.containsMatchIn(role)
    val wantsFrontend = !skipDsa && (fullstack || frontendHint || genericSwe)
    val wantsBackend = !skipDsa && (fullstack || backendHint || genericSwe)
    val wantsDsa = !skipDsa && !NO_DSA.containsMatchIn(hay) && (DSA_JD.containsMatchIn(hay) || companyWantsDsa(company))
    val wantsSystemDesign = !skipDsa && SENIOR.containsMatchIn(role) && (wantsBackend || fullstack || genericSwe)
    val stacks = mutableListOf<String>()
    if (fullstack || (wantsFrontend && wantsBackend) || genericSwe) stacks += "fullstack"
    else {
        if (wantsFrontend) stacks += "frontend"
        if (wantsBackend) stacks += "backend"
    }
    if (MOBILE.containsMatchIn(hay)) stacks += "mobile"
    if (DATA.containsMatchIn(hay)) stacks += "data"
    if (stacks.isEmpty()) stacks += if (skipDsa) roleKind(role) else "other"
    return DetectedPrep(stacks, wantsFrontend, wantsBackend, wantsDsa, wantsSystemDesign)
}

fun companyWantsDsa(company: String): Boolean {
    val key = normalizeCompany(company)
    if (key.isEmpty()) return false
    return DSA_COMPANIES.any { key == it || key.startsWith("$it ") || key.endsWith(" $it") }
}

fun normalizeCompany(company: String): String = genuineDetail(company).lowercase()
    .replace(Regex("[^a-z0-9 ]+"), " ")
    .replace(Regex("\\b(inc|ltd|llc|llp|pvt|private|limited|technologies|technology|labs|lab|software|solutions|systems|corp|corporation|india|co|the)\\b"), " ")
    .replace(Regex("\\s+"), " ").trim()

fun splitSkills(value: String): List<String> {
    val seen = HashSet<String>()
    return value.split(Regex("[,|/•;]+")).map { genuineDetail(it) }.filter { it.isNotEmpty() && seen.add(it.lowercase()) }
}

/** Pulls the JSON object out of an AI answer, even inside a ``` fence. */
fun readJsonObjectText(text: String): String {
    val trimmed = text.trim()
    val fenced = Regex("```(?:json)?\\s*([\\s\\S]*?)```").find(trimmed)
    val body = (fenced?.groupValues?.get(1) ?: trimmed).trim()
    val start = body.indexOf('{')
    val end = body.lastIndexOf('}')
    require(start >= 0 && end > start) { "The AI did not return JSON." }
    return body.substring(start, end + 1)
}

private fun roleKind(role: String): String {
    val text = role.lowercase()
    return when {
        "design" in text -> "design"
        Regex("market|seo|content|copy").containsMatchIn(text) -> "marketing"
        Regex("sales|account").containsMatchIn(text) -> "sales"
        Regex("\\bhr\\b|recruit").containsMatchIn(text) -> "people"
        else -> "other"
    }
}

// ---- prepBanks.ts: local questions used when AI is off or a section fails ----

fun buildLocalGuide(company: String, role: String, jd: String, matching: List<String>, missing: List<String>, profile: ProfileConfig, detected: DetectedPrep): PrepGuide {
    val companyName = genuineDetail(company).ifEmpty { "this company" }
    val roleName = genuineDetail(role).ifEmpty { "this role" }
    val skills = pickSkills(matching, profile.skills, jd)
    val sections = listOf(
        section("hr", "HR", true, "Every interview starts here.", hrItems(profile, companyName, roleName)),
        section("skills", "Skills", skills.isNotEmpty(), if (skills.isNotEmpty()) "Questions on skills this job and your profile share." else "Add skills on your profile or the sheet to get this section.", skillItems(skills, profile)),
        section("frontend", "Frontend", detected.wantsFrontend, if (detected.wantsFrontend) "The role or job description points at frontend work." else "This job does not look like a frontend screen.", FRONTEND_ITEMS),
        section("backend", "Backend", detected.wantsBackend, if (detected.wantsBackend) "The role or job description points at backend work." else "This job does not look like a backend screen.", BACKEND_ITEMS),
        section("dsa", "DSA", detected.wantsDsa, if (detected.wantsDsa) "This company or the job description usually includes a coding round." else "Nothing here says they run a DSA round. Skip unless they confirm one.", DSA_ITEMS),
        section("design", "System design", detected.wantsSystemDesign, if (detected.wantsSystemDesign) "Senior backend or fullstack roles often add a design round." else "This level of role usually skips a long design round.", DESIGN_ITEMS),
    )
    return PrepGuide(
        brief = PrepBrief(
            company = genuineDetail(company), role = genuineDetail(role), stack = detected.stacks,
            rounds = defaultRounds(detected, companyName), whatTheyLookFor = lookFor(matching, detected, roleName),
            studyFocus = studyFocus(missing, detected), wantsDsa = detected.wantsDsa, wantsSystemDesign = detected.wantsSystemDesign,
            wantsFrontend = detected.wantsFrontend, wantsBackend = detected.wantsBackend,
        ),
        fit = PrepFit(matching, missing, howToTalk(matching, missing, profile, companyName, roleName)),
        sections = sections,
        plan = defaultPlan(detected, missing, companyName),
    )
}

fun defaultRounds(detected: DetectedPrep, company: String): List<PrepRound> = buildList {
    add(PrepRound("Recruiter screen", "Story, notice period, and why this role.", "Name $company and the work, not a generic “growth” line."))
    add(PrepRound("HR / behavioral", "Conflict, ownership, and how you work with others.", "Use one real story. Keep the result honest."))
    if (detected.wantsFrontend || detected.wantsBackend) {
        add(PrepRound("Technical",
            if (detected.wantsFrontend && detected.wantsBackend) "Frontend and backend of the stack they listed." else if (detected.wantsFrontend) "UI, state, and browser performance." else "APIs, data, and failure cases.",
            "Talk through a real change you shipped, then the tradeoff."))
    }
    if (detected.wantsDsa) add(PrepRound("DSA", "Arrays, strings, hashing, trees, and graphs at medium depth.", "Say the brute force, then the better approach, then code."))
    if (detected.wantsSystemDesign) add(PrepRound("System design", "APIs, storage, and how the design fails.", "Start with users and constraints. Do not jump to Kafka."))
    add(PrepRound("Hiring manager", "Fit with the team and the problems they actually have.", "Ask what the first six weeks look like."))
}

private fun lookFor(matching: List<String>, detected: DetectedPrep, role: String): List<String> = buildList {
    add("Clear evidence you can do the ${role.ifEmpty { "work" }} they posted.")
    add("A short story of a change you owned end to end.")
    if (matching.isNotEmpty()) add("Comfort with ${matching.take(3).joinToString(", ")}.")
    if (detected.wantsDsa) add("You can talk through a coding problem out loud.")
    if (detected.wantsSystemDesign) add("You can sketch a service and name the bottlenecks.")
}.take(6)

private fun studyFocus(missing: List<String>, detected: DetectedPrep): List<String> {
    val items = mutableListOf<String>()
    if (missing.isNotEmpty()) items += "Close the gap on ${missing.take(3).joinToString(", ")}."
    items += "Write a 90-second “tell me about yourself” tied to this role."
    if (detected.wantsFrontend) items += "Rehearse React state, rendering, and one performance story."
    if (detected.wantsBackend) items += "Rehearse APIs, indexes, and what you do when a dependency dies."
    if (detected.wantsDsa) items += "Work two medium array/hash problems out loud every day."
    if (detected.wantsSystemDesign) items += "Sketch one service you have used: reads, writes, and failure."
    if (items.size < 3) items += "Prepare two questions for them about the team and the work."
    return items.take(6)
}

private fun firstJob(profile: ProfileConfig) =
    profile.experience.firstOrNull { it.title.isNotBlank() || it.company.isNotBlank() || it.bullets.any { b -> genuineDetail(b).isNotEmpty() } }

private fun howToTalk(matching: List<String>, missing: List<String>, profile: ProfileConfig, company: String, role: String): List<String> {
    val job = firstJob(profile)
    val lines = mutableListOf(
        if (job != null) "Lead with ${job.title.ifBlank { "your latest work" }}${if (job.company.isNotBlank()) " at ${job.company}" else ""}, then connect it to $role at $company."
        else "Add experience on your profile, then connect a real project to $role at $company.",
    )
    if (matching.isNotEmpty()) lines += "Open with the overlap: ${matching.take(4).joinToString(", ")}."
    lines += if (missing.isNotEmpty()) {
        "For ${missing.take(2).joinToString(" and ")}, say what is close, what you would learn first, and a time you picked up something similar. Do not pretend you have shipped it."
    } else {
        "If they ask about a gap, pick a nearby skill you have used and say what you would learn first."
    }
    return lines
}

private fun defaultPlan(detected: DetectedPrep, missing: List<String>, company: String): List<PrepDay> = buildList {
    add(PrepDay("Day 1", listOf("Read the $company page and write why this role.", "Rehearse “tell me about yourself” and one project story.", "List two questions you will ask them.")))
    add(PrepDay("Day 2", listOf("Answer the HR set out loud.", "Write a STAR story for conflict and for a miss.",
        if (missing.isNotEmpty()) "Study the gap: ${missing.take(2).joinToString(", ")}." else "Review the skills this job already matches.")))
    if (detected.wantsFrontend || detected.wantsBackend) {
        add(PrepDay("Day 3", listOf(
            if (detected.wantsFrontend) "Walk through React rendering and one UI bug you fixed." else "Walk through an API you designed and how you tested it.",
            if (detected.wantsBackend) "Explain indexes, transactions, and a production failure." else "Explain performance and accessibility on a real page.",
        )))
    }
    if (detected.wantsDsa) add(PrepDay("Day 4", listOf("Solve two DSA problems from this guide out loud.", "Redo yesterday’s miss without looking at the answer.")))
    if (detected.wantsSystemDesign) add(PrepDay("Design day", listOf("Sketch the design item in this guide.", "Name storage, bottlenecks, and how you would roll it out.")))
    add(PrepDay("Day before", listOf("Do a 30-minute mock with the HR and technical tabs.", "Sleep. Do not cram new topics.")))
}

private fun hrItems(profile: ProfileConfig, company: String, role: String): List<PrepItem> {
    val job = firstJob(profile)
    val name = genuineDetail(profile.fullName).ifEmpty { "I" }
    val headline = genuineDetail(profile.headline)
    val summary = genuineProse(profile.summary)
    val project = job?.let { listOf(it.title, it.company).filter { s -> s.isNotBlank() }.joinToString(" at ") }.orEmpty()
    val bullet = job?.bullets?.firstOrNull { genuineDetail(it).isNotEmpty() }.orEmpty()
    return stamp("hr", listOf(
        qa("Tell me about yourself.", listOf(
            if (headline.isNotEmpty()) "$name — $headline." else "$name.",
            summary.ifEmpty { if (project.isNotEmpty()) "Most recently $project." else "Walk through your latest real role, then why this one." },
            "I am interested in the $role role at $company because it uses work I already do.",
        ).joinToString(" "), "They are checking that you can tell a short, honest story."),
        qa("Why $company?", "Tie the answer to the product or the $role work, not to “growth” or “brand”. If you only know the job post, say what in the description matches work you have done, and what you want to learn there.", "Generic praise is easy to spot."),
        qa("Why this $role role?", if (project.isNotEmpty()) "I have been doing $project. This role looks like the next place to do that work with $company’s problems."
            else "Point at two lines in the job description that match work you have actually done. Leave out anything you have not shipped.", "They want a reason that belongs to you."),
        qa("Walk me through a project you owned.", if (bullet.isNotEmpty()) "Situation: $project. Task: I owned the work. Action: $bullet Result: stay with what actually happened. Do not add a metric you cannot defend."
            else "Pick one project from your profile. Situation, the task you owned, what you did, and the real result. If a number is not on the profile, leave it out.", "Ownership matters more than the stack."),
        qa("Tell me about a time you disagreed with someone.", "Use a real disagreement. Name the goal you shared, what you said, what you changed, and what shipped. Do not make the other person the villain.", "They are listening for respect and a decision."),
        qa("Tell me about a time something went wrong.", "Pick a miss you still stand behind. What you missed, how you found it, who you told, and what you changed so it would not repeat. Do not invent a happy ending.", "Blame-shifting ends the interview."),
        qa("What are you weak at, and what are you doing about it?", profile.skills.lastOrNull()?.let { "I am still tightening $it for this kind of $role work. I practice it on the next change I ship, and I ask for review when I am unsure." }
            ?: "Name a real gap from this job, say how you are closing it, and give one example of learning something similar. Do not pick “I work too hard”.", "A fake weakness (“I care too much”) wastes the question."),
        qa("Do you have questions for us?", "Ask what the first six weeks look like on this $role team, what a strong hire did last year, and what is hard about the work right now. Write the answers down.", "No questions reads as no interest."),
    ))
}

private fun skillItems(skills: List<String>, profile: ProfileConfig): List<PrepItem> {
    val items = mutableListOf<PrepItem>()
    for (skill in skills.take(6)) {
        items += qa("How have you used $skill in real work?", skillAnswer(profile, skill), "The job or your profile lists $skill.")
        items += qa("What do you watch for when you use $skill in production?", "Talk about failure, not the happy path: how you test it, how you know it broke, and what you would not put in a first version. Stay with $skill you have actually used.", "Depth beats a list of features.")
    }
    return stamp("skills", items.take(10))
}

private fun skillAnswer(profile: ProfileConfig, skill: String): String {
    val needle = skill.lowercase()
    for (job in profile.experience) {
        val hit = job.bullets.firstOrNull { it.lowercase().contains(needle) }
        if (hit != null) {
            val where = listOf(job.title, job.company).filter { it.isNotBlank() }.joinToString(" at ")
            return "${if (where.isNotEmpty()) "$where: " else ""}${genuineDetail(hit)}. That is the $skill work I can defend. I will not add tools I have not used."
        }
    }
    if (profile.skills.any { it.lowercase() == needle }) {
        return "$skill is on my profile. I will describe one concrete use and stop there. If I have not shipped it, I will say so and talk about the closest thing I have shipped."
    }
    return "$skill is on the job. I will say what is closest on my profile and what I would learn first. I will not claim a project I do not have."
}

private fun pickSkills(matching: List<String>, profileSkills: List<String>, jd: String): List<String> {
    val hay = jd.lowercase()
    val merged = matching + profileSkills.filter { hay.contains(it.lowercase()) } + profileSkills
    val seen = HashSet<String>()
    return merged.map { genuineDetail(it) }.filter { it.isNotEmpty() && seen.add(it.lowercase()) }.take(6)
}

private fun section(id: String, title: String, included: Boolean, reason: String, items: List<PrepItem>) =
    PrepSection(id, title, included, reason, if (included) items else emptyList())

private fun stamp(sectionId: String, items: List<PrepItem>) = items.mapIndexed { i, item -> item.copy(id = "$sectionId-${i + 1}") }

private fun qa(question: String, answer: String, why: String) = PrepItem(kind = "qa", question = question, answer = answer, why = why)

private fun topic(question: String, answer: String, why: String) = PrepItem(kind = "topic", question = question, answer = answer, why = why)

private fun dsa(question: String, difficulty: String, topics: List<String>, approach: String, code: String, answer: String) =
    PrepItem(kind = "dsa", question = question, answer = answer, why = "Original practice problem. Talk first, then code.", difficulty = difficulty, topics = topics, approach = approach, code = code)

private val FRONTEND_ITEMS = stamp("frontend", listOf(
    qa("What happens when React state updates?", "setState schedules a re-render. React groups updates, renders the tree, diffs the virtual DOM, and commits DOM changes. Stale closures happen when an effect or handler captured an old value. I fix that with the right dependency list or a functional update.", "They want the render cycle, not “it re-renders”."),
    qa("Controlled vs uncontrolled inputs.", "A controlled input takes value and onChange from React. An uncontrolled input keeps its own DOM value and is read through a ref. I use controlled inputs when the UI must react to each keystroke, and uncontrolled when I only need the value on submit.", "Forms show whether you have shipped UI."),
    qa("How do you keep a list from becoming slow?", "I give items stable keys from data, not the index when the list can reorder. I virtualize long lists, avoid new object/function identity in hot rows when it matters, and measure before memoizing everything.", "Performance answers need a measurement habit."),
    qa("Explain the browser event loop in one minute.", "JavaScript is single-threaded. The call stack runs now. The task queue (timers, I/O) and microtask queue (promises) wait. After the stack clears, microtasks run, then a macrotask, then rendering can happen. A long stack task freezes the page.", "This separates people who have debugged jank."),
    qa("How do you handle accessibility on a custom control?", "If a native button or input works, I use it. If I build a widget, it needs a role, keyboard support, a name, and visible focus. I check it with a keyboard and a screen reader, not only with a color contrast plugin.", "A11y is often the follow-up."),
    qa("Client state vs server state.", "UI state (tabs, open menus) lives in the component. Server state (lists, details) has a cache, a stale time, and an error state. I do not copy a server list into Redux unless several distant screens must edit it.", "This shows you have shipped more than a demo."),
))

private val BACKEND_ITEMS = stamp("backend", listOf(
    qa("How do you design a small HTTP API?", "I start from the use case, not the database. Resources get stable URLs, verbs stay honest, errors have a code and a message, and I version only when I must break a client. I write the unhappy path first: 400, 401, 404, 409, 429.", "They want judgment, not a framework tour."),
    qa("What does an index actually do?", "An index is a separate structure that lets the database find rows without a full scan. I index columns used in WHERE and JOIN, keep them narrow, and I do not index everything — writes and storage get more expensive. EXPLAIN is how I check.", "Indexes are the most common backend screen."),
    qa("Transactions and isolation — when do you need them?", "A transaction groups writes that must all land or all roll back. I use one when two tables must stay in sync. I keep it short. If two users can edit the same row, I say what isolation I want and how I would retry a conflict.", "Money and seats are the usual examples."),
    qa("What do you do when a dependency times out?", "Fail fast, with a deadline. Retry only if the call is idempotent. Back off. Show the user a clear error or a degraded path. Log the dependency name and the latency. A queue is for work that can wait, not for hiding a broken service.", "Timeouts show whether you have run production systems."),
    qa("How do you authenticate an API?", "A short-lived token that names the user and the scopes, sent on each request. Passwords stay hashed. Secrets stay out of the repo. I distinguish authentication (who) from authorization (what they may do) and I test a missing and an expired token.", "Auth is the usual follow-up after CRUD."),
    qa("Caching — what would you cache, and what would you not?", "I cache expensive, mostly-read data with a TTL and a key that includes every input that changes the result. I do not cache per-user secrets or anything that must be correct the moment it changes unless I have a way to bust it.", "A wrong cache is worse than no cache."),
))

private val DSA_ITEMS = stamp("dsa", listOf(
    dsa("Pair sum. Given a list of integers and a target, return the indices of two different items that add up to the target. There is exactly one pair.", "easy", listOf("arrays", "hashing"),
        "Walk once. For each number, look up target - number in a map of values you have already seen. If it is there, return both indices. Otherwise store the current value. O(n) time, O(n) space.",
        """function pairSum(nums, target) {
  const seen = new Map()
  for (let i = 0; i < nums.length; i++) {
    const need = target - nums[i]
    if (seen.has(need)) return [seen.get(need), i]
    seen.set(nums[i], i)
  }
  return []
}""", "Say the nested-loop version first, then the map. Ask if values may repeat."),
    dsa("Longest unique window. Given a string, return the length of the longest substring that contains no repeated character.", "medium", listOf("strings", "sliding window"),
        "Keep a window [left, right] and the last index of each character. When s[right] was seen at or after left, move left to that index + 1. Track the best width. O(n) time.",
        """function longestUnique(s) {
  const last = new Map()
  let left = 0
  let best = 0
  for (let right = 0; right < s.length; right++) {
    const prev = last.get(s[right])
    if (prev !== undefined && prev >= left) left = prev + 1
    last.set(s[right], right)
    best = Math.max(best, right - left + 1)
  }
  return best
}""", "Draw the window on a short example such as \"abba\" before you code."),
    dsa("Merge busy slots. You are given closed intervals [start, end]. Merge every pair that overlaps or touches and return the combined list sorted by start.", "medium", listOf("intervals", "sorting"),
        "Sort by start. Push the first interval. For each next one, if it starts at or before the current end, extend the end. Otherwise push a new interval.",
        """function mergeSlots(slots) {
  const items = [...slots].sort((a, b) => a[0] - b[0])
  const out = [items[0]]
  for (let i = 1; i < items.length; i++) {
    const last = out[out.length - 1]
    if (items[i][0] <= last[1]) last[1] = Math.max(last[1], items[i][1])
    else out.push([...items[i]])
  }
  return out
}""", "Ask whether touching ends count as overlap. This version merges them."),
    dsa("Level walk. Given the root of a binary tree, return the values grouped by depth, left to right.", "medium", listOf("trees", "bfs"),
        "Breadth-first search with a queue. The queue length at the start of a loop is the size of the current level. Push left then right.",
        """function levels(root) {
  if (!root) return []
  const out = []
  const queue = [root]
  while (queue.length) {
    const width = queue.length
    const row = []
    for (let i = 0; i < width; i++) {
      const node = queue.shift()
      row.push(node.val)
      if (node.left) queue.push(node.left)
      if (node.right) queue.push(node.right)
    }
    out.push(row)
  }
  return out
}""", "Name BFS. Recursion by depth also works if you pass the depth."),
    dsa("Shortest path in a grid. A grid of 0 (open) and 1 (blocked). You start at the top-left and may move up, down, left, or right. Return the fewest steps to the bottom-right, or -1 if there is no path.", "medium", listOf("graphs", "bfs"),
        "BFS from the start. Each move costs 1, so the first time you reach the end is the shortest path. Mark visited as you enqueue so you do not revisit a cell.",
        """function shortestPath(grid) {
  const rows = grid.length
  const cols = grid[0].length
  if (grid[0][0] === 1 || grid[rows - 1][cols - 1] === 1) return -1
  const queue = [[0, 0, 1]]
  grid[0][0] = 1
  const dirs = [[1, 0], [-1, 0], [0, 1], [0, -1]]
  while (queue.length) {
    const [r, c, steps] = queue.shift()
    if (r === rows - 1 && c === cols - 1) return steps
    for (const [dr, dc] of dirs) {
      const nr = r + dr
      const nc = c + dc
      if (nr < 0 || nc < 0 || nr >= rows || nc >= cols || grid[nr][nc] === 1) continue
      grid[nr][nc] = 1
      queue.push([nr, nc, steps + 1])
    }
  }
  return -1
}""", "DFS can find a path but not the shortest one on an unweighted grid."),
    dsa("Top scores. Given a list of names (duplicates allowed) and an integer k, return the k names that appear most often. Ties may break any way you like.", "medium", listOf("hashing", "heap"),
        "Count frequencies in a map. Keep the top k with a size-k heap, or sort the unique names by count if n is small. Say both and pick the simple one unless they ask for O(n log k).",
        """function topNames(names, k) {
  const count = new Map()
  for (const name of names) count.set(name, (count.get(name) || 0) + 1)
  return [...count.entries()]
    .sort((a, b) => b[1] - a[1])
    .slice(0, k)
    .map(([name]) => name)
}""", "Ask how they want ties broken before you code."),
))

private val DESIGN_ITEMS = stamp("design", listOf(
    topic("Design a URL shortener.", "Clarify write and read volume. Writes: take a URL, mint a short code, store the pair. Reads: look up the code and redirect. Use a unique index on the code, a cache on hot keys, and a 301/302 decision. Talk through collisions, expiry, and custom aliases. Do not start with Kafka.", "A classic first design question."),
    topic("Design a news feed for a small app.", "Start with one user opening the app. Fan-out on write is simple at small scale: write a row per follower. Fan-out on read queries followed authors at read time. Pick one, name the bottleneck (huge celebrity writes, or slow reads), and say how you would page and cache.", "They want a choice and a bottleneck, not a logo salad."),
    topic("How would you roll out a breaking API change?", "Add the new field or route first. Ship clients that accept both. Wait until old clients are gone, or keep a versioned path. Feature flags and a metric on the old path tell you when it is safe to remove.", "Seniors are judged on change management."),
))
