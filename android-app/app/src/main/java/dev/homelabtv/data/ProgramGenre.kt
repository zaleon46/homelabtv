package dev.homelabtv.data

import java.util.Locale
import java.text.Normalizer

/** Broad, stable guide color groups. The original XMLTV categories are retained. */
enum class ProgramGenre(val label: String) {
    MOVIE("Movie"),
    SPORTS("Sports"),
    NEWS("News"),
    COMEDY("Comedy"),
    DRAMA("Drama"),
    CHILDREN("Kids"),
    FACTUAL("Documentary / Lifestyle"),
    ENTERTAINMENT("Entertainment"),
    GAME_SHOW("Game Show"),
    REALITY("Reality / True Crime"),
    TALK_SHOW("Talk Show"),
    RELIGIOUS("Religious"),
    PAID("Shopping / Paid"),
    OTHER("Other"),
}

private val CATEGORY_SEPARATOR = Regex("[^a-z0-9]+")
private val DIACRITICS = Regex("\\p{M}+")

// Exact normalized titles only, not keyword matching. Correct known reality
// listings that sometimes have only generic or misleading metadata, and
// recognize common game shows when the feed omits their genre.
private val REALITY_TITLE_OVERRIDES = setOf(
    "cops reloaded", "cheaters", "snapped", "snapped killer moms",
    "pawn stars", "cajun pawn stars", "counting cars", "swamp people",
    "the liquidator", "hardcore pawn", "shipping wars", "storage wars",
    "storage wars texas", "storage hunters", "american pickers", "american hoggers",
    "ax men", "ice road truckers", "wicked tuna", "hoarders", "dog the bounty hunter",
    "wahlburgers", "gene simmons family jewels", "the curse of oak island",
    "judge mathis", "judge judy", "hot bench", "couples court with the cutlers",
    "lauren lake s paternity court", "the people s court", "caso cerrado",
    "jail", "car chase", "bounty tank", "parking wars", "neighborhood wars",
    "world s wildest police videos", "customer wars", "most daring", "speeders",
    "live pd presents", "live pd presents pd cam", "live pd police patrol",
    "court cam", "bodycam", "body cam", "cold case files", "cold justice",
    "corrupt crimes", "forensic files", "f2 forensic factor", "the fbi files",
    "the new detectives case studies in forensic science", "dr g medical examiner",
    "unsolved mysteries", "catfish murders", "homicide for the holidays",
    "the christmas killings", "buried in the backyard", "sunshine slayings",
    "the real murders of atlanta", "someone they knew with tamron hall",
    "bloodline detectives", "prime crime", "vpi vinnie politan investigates",
    "judgment with ashleigh banfield", "sidebar with jesse weber",
    "below deck", "selling mega mansions", "icrime with elizabeth vargas",
    "live rescue emergency response", "most shocking", "world s most amazing videos",
    "whacked out crashes", "most outrageous crimes", "murder usa",
    "tribunal justice", "cutlers court", "adam s law", "divorce court",
    "mathis court with judge mathis", "we the people with judge lauren lake",
    "veredicto final", "growing up gotti", "ozzy and jack s world detour",
    "the siders 16 ohio house of horrors", "how not to hire a hitman",
    // Exact-title corrections from the December 20 lineup audit.
    "prosecuting evil with kelly siegler", "crime expose with nancy o dell", "hell s kitchen",
    "harlan coben s final twist", "police 24 7", "police 24 7 on the beat", "rica famosa latina",
    "entrepreneur elevator pitch", "make48", "mi sueno es bailar",
)
private val NEWS_TITLE_OVERRIDES = setOf(
    "inside edition", "inside edition weekend", "dateline", "dateline nbc",
    "dateline secrets uncovered", "dateline unforgettable", "48 hours",
    "america s voice live",
    // Exact-title corrections from the December 20 lineup audit.
    "60 minutes", "full measure with sharyl attkisson", "inside politics nashville",
    "esta semana con ilia calderon y enrique acevedo",
)
private val TALK_SHOW_TITLES = setOf(
    "the tonight show starring jimmy fallon", "jimmy kimmel live",
    "the late show with stephen colbert", "late night with seth meyers",
    "the view", "the talk", "the kelly clarkson show", "tamron hall",
    "the jennifer hudson show", "live with kelly and mark",
    "the suki and scott show", "top influencers talk show",
    "the ramsey show", "big biz show", "beyond the brand", "screen chatter",
    "firing line with margaret hoover", "la mesa caliente", "desiguales",
    // Exact-title corrections from the December 20 lineup audit.
    "acercate a rocio", "the open mind", "live from the lbj library with mark updegrove",
    "story in the public square", "balancing act with john katko",
    "perspectives with alana mclaughlin", "out about today in nashville", "talk with audrey",
    "el chal con pao sasso", "el vicky van show", "rock review", "laura flanders friends",
    "tu conexion", "tianliang s talk show",
)
// Scrabble is incorrectly tagged Sports by TitanTV. Keep audited game-show
// corrections separate from the general fallback for potentially ambiguous titles.
private val GAME_SHOW_TITLE_OVERRIDES = setOf(
    "scrabble",
    // Exact-title corrections from the December 20 lineup audit.
    "me caigo de risa",
)
private val GAME_SHOW_TITLES = setOf(
    "jeopardy", "wheel of fortune", "family feud", "celebrity family feud",
    "the price is right", "the price is right at night", "lets make a deal",
    "let s make a deal", "match game", "who wants to be a millionaire",
    "the 100 000 pyramid", "the 100000 pyramid",
    "tipping point", "press your luck", "deal or no deal", "the chase",
    "minuto para ganar", "100 latinos dijeron", "piensa rapido",
)

// Corrections based on the actual guide export, not generic keywords such
// as "true" or "information". Movie and paid listings retain priority.
private val LIFESTYLE_TITLE_OVERRIDES = setOf(
    "namaste", "namaste yoga", "the unexplained", "the unxplained",
    "the unxplained special presentation", "history s mysteries",
    "clash of warriors", "the toys that built america", "cryptid the swamp beast",
    "dook chase a chef s journey", "wine first", "tennessee crossroads",
    "ancient roads from christ to constantine", "finding your roots",
    "american masters", "frontline", "pov shorts", "joseph rosendo s steppin out",
    "aging untold", "only in america with larry the cable guy",
    "rides with jay thomas", "lokar car show", "volunteer woodworker",
    "lucy worsley s keys to the castle", "getting green", "biography",
    "mysteries of the bible", "stories from the stage",
    // Automotive projects, gear, fishing and outdoor lifestyle are not
    // competitive sports merely because they air on a sports network.
    "carcass", "truck tech", "detroit muscle", "engine power",
    "power nation builds", "powernation builds", "powernation", "power nation",
    "music city trucks", "blacktop speed shop", "motorz", "classic restos",
    "field stream", "dirt trails", "charlie moore no offense",
    "saltwater experience", "into the blue", "chasin the sun",
    "canadian whitetails", "americana outdoors", "outdoor eats",
    "cabela s deer gear", "bc outdoors sport fishing tv", "wingshooting usa",
    "angling edge adventures", "the outdoorsman with max mcneely",
    "fishing and hunting texas", "fishing hunting texas",
    // Exact-title corrections from the December 20 lineup audit.
    "history with david rubenstein", "america s heartland", "america s heartland classics",
    "local usa", "independent lens", "crime and punishment in america", "flavor of poland",
    "view finders", "world s greatest cemeteries", "mary berry s ultimate christmas",
    "celebrity antiques road trip", "start up", "fork hammer", "japanology plus", "journeys in japan",
    "science world", "beautiful taiwan", "elizabeth stanton s great big world",
    "small town big deal christmas across america", "the famous authors series", "canfield roots",
    "the legacy list with matt paxton", "coop dreams",
    "the healing mind overcoming anxiety worry and stress with dr martin rossman",
    "curiosity los secretos del universo", "curiosity ciencia para genios malvados",
    "curiosity ingenieria del futuro", "curiosity gigantes",
    "apollo 8 mankind s epic journey", "world war ii chronicles",
)
private val SCRIPTED_TITLE_OVERRIDES = setOf(
    "macgyver", "walker texas ranger", "bones", "wanted dead or alive",
    "alfred hitchcock presents", "the a team", "the adventures of jim bowie",
    "hart to hart", "charlie s angels", "csi ny", "the saint", "tombstone territory",
    "rin tin tin k9 cop", "triunfo del amor", "amor en navidad",
    "reina de corazones", "sabor a ti entre historias y secretos",
    "tierra de amor y coraje", "infinito amor", "rosario tijeras",
    // Exact-title corrections from the December 20 lineup audit.
    "bonanza", "fbi", "law order special victims unit", "the roy rogers show", "the texan",
    "tour of duty", "father dowling mysteries", "lethal weapon",
)
private val COMEDY_TITLE_OVERRIDES = setOf("george lopez", "half half")
private val CHILDREN_TITLE_OVERRIDES = setOf(
    "rosie s rules", "alma s way", "the reading league s reading buddies",
    "timeless tales from hallmark", "the woody woodpecker and casper hour",
    // Exact-title corrections from the December 20 lineup audit.
    "lyla in the loop", "super why s comic book adventures", "skillsville",
    "how the grinch stole christmas", "linus the lionhearted", "a miser brothers christmas",
    "the little rascals christmas special",
)
private val RELIGIOUS_TITLE_OVERRIDES = setOf(
    "god tv today", "o holy night of worship", "a significant life",
    "fwc music", "praise music videos", "worship extreme", "gaither gospel hour",
    "awaken the wonder caleb wampler", "700 club classic",
    // Exact-title corrections from the December 20 lineup audit.
    "travel the road", "amazing facts tv programming", "jonathan shuttlesworth",
)
private val ENTERTAINMENT_TITLE_OVERRIDES = setOf(
    "gameloop", "game loop",
    // Exact-title corrections from the December 20 lineup audit.
    "trutv top funniest", "family film and tv awards", "celebration of service to america awards",
    "the broadway show w tamsen fadal", "trans siberian orchestra the ghost of christmas eve",
    "peace on earth christmas with the tabernacle choir",
    "season of light christmas with the tabernacle choir",
    "the st olaf christmas festival our hope for years to come", "the spirit of christmas",
    "voice of hope", "2026 magnificent mile lights festival",
    "disney parks magical christmas day parade", "the 94th annual hollywood christmas parade",
    "best christmas movies ever", "the top 12 greatest christmas movies of all time",
    "vix musica sessions",
)
private val PAID_TITLE_OVERRIDES = setOf(
    "paid program", "paid programming", "programa pagado",
    "liquidation channel programming", "super smackdown doorbusters",
)
private val SPORT_TITLE_OVERRIDES = setOf(
    "bein sports xtra programming", "bein sports xtra",
    "all women s sports network", "all womens sports network",
    "inside smashville", "world tennis", "nwa into the fire", "exatlon estados unidos",
)
private val TITLE_OVERRIDES = listOf(
    ProgramGenre.GAME_SHOW to GAME_SHOW_TITLE_OVERRIDES,
    ProgramGenre.REALITY to REALITY_TITLE_OVERRIDES,
    ProgramGenre.NEWS to NEWS_TITLE_OVERRIDES,
    ProgramGenre.TALK_SHOW to TALK_SHOW_TITLES,
    ProgramGenre.FACTUAL to LIFESTYLE_TITLE_OVERRIDES,
    ProgramGenre.DRAMA to SCRIPTED_TITLE_OVERRIDES,
    ProgramGenre.COMEDY to COMEDY_TITLE_OVERRIDES,
    ProgramGenre.CHILDREN to CHILDREN_TITLE_OVERRIDES,
    ProgramGenre.RELIGIOUS to RELIGIOUS_TITLE_OVERRIDES,
    ProgramGenre.ENTERTAINMENT to ENTERTAINMENT_TITLE_OVERRIDES,
    ProgramGenre.PAID to PAID_TITLE_OVERRIDES,
    ProgramGenre.SPORTS to SPORT_TITLE_OVERRIDES,
).flatMap { (genre, titles) -> titles.map { it to genre } }.toMap()

// These titles describe a schedule slot, not a stable series or a known show.
private val EMPTY_LISTING_TITLES = setOf("", "to be announced", "tba", "no listings", "no program information")
private val GENERIC_TITLES = setOf(
    "", "to be announced", "tba", "no listings", "no program information",
    "informational programming", "local programming", "programming",
    "special", "christmas special", "lifestyle", "movie", "movie to be announced",
    "paid program", "paid programming", "programa pagado", "cartoons", "news", "sports",
)
internal fun isGenericGenreTitle(title: String): Boolean = title in GENERIC_TITLES

// Match the named station/network, never its physical channel number.
// The same virtual channel may carry a different station in another market.
private val CHANNEL_NUMBER_PREFIX = Regex("""^\s*\d+(?:[.-]\d+)?\s+""")
internal fun normalizeGenreName(value: String?): String =
    value?.let { Normalizer.normalize(it, Normalizer.Form.NFD) }
        ?.replace(DIACRITICS, "")?.lowercase(Locale.US)
        ?.replace(CATEGORY_SEPARATOR, " ")?.trim().orEmpty()

private fun networkGenre(name: String?): ProgramGenre? =
    when (normalizeGenreName(name?.replace(CHANNEL_NUMBER_PREFIX, ""))) {
        "barktv", "bark tv", "wiiw ld8" -> ProgramGenre.FACTUAL
        "all women s sports network", "all womens sports network", "awsn",
        "wiiw ld4" -> ProgramGenre.SPORTS
        // Commerce-only lineups observed in the export (including simulcasts).
        "hsn", "qvc", "qvc2", "qvc 2", "jtv", "shop lc", "wsmv shp",
        "wrtn ld7", "wctz ld5", "wjde cd6", "wjde d13", "whtn dt4" -> ProgramGenre.PAID
        "courttv", "court tv", "busted" -> ProgramGenre.REALITY
        "gameshc", "game show central" -> ProgramGenre.GAME_SHOW
        "npt 3", "pbs kids" -> ProgramGenre.CHILDREN
        "wiiw ld2", "wjde cd5", "whtndt", "whtn dt3", "wpgd dt", "wpgd dt3" -> ProgramGenre.RELIGIOUS
        else -> null
    }

/**
 * TitanTV includes broad tags such as Series/Other alongside specific genres.
 * Ignore generic tags and choose a stable primary genre independently of
 * category ordering. Use a small exact-title list for known exceptions.
 */
fun classifyProgramGenre(
    categories: List<String>?,
    flag: String? = null,
    title: String? = null,
    channelName: String? = null,
): ProgramGenre {
    return classifyPreparedGenre(
        categoryWords(categories), flag, title, normalizeGenreName(title), networkGenre(channelName),
    ) { networkGenre(title) }
}

private fun categoryWords(categories: List<String>?): Set<String> =
    categories.orEmpty()
        .flatMap { it.lowercase(Locale.US).split(CATEGORY_SEPARATOR) }
        .toSet()

/**
 * Reuse identical classification inputs across the entire guide build.
 * Only the station's inferred genre can affect the classification, not its
 * name by itself. Series consensus remains a separate per-station operation.
 * All caches are temporary and discarded once the index is complete.
 */
internal class GuideGenreClassifier {
    private data class Key(
        val title: String?,
        val categories: List<String>?,
        val flag: String?,
        val stationGenre: ProgramGenre?,
    )

    private val titles = mutableMapOf<String?, String>()
    private val networks = mutableMapOf<String?, ProgramGenre?>()
    private val tags = mutableMapOf<List<String>?, Set<String>>()
    private val classifications = mutableMapOf<Key, ProgramGenre>()

    fun normalizedTitle(title: String?): String =
        titles.getOrPut(title) { normalizeGenreName(title) }

    fun stationGenre(name: String?): ProgramGenre? {
        // getOrPut would recompute a cached null (most stations).
        if (!networks.containsKey(name)) networks[name] = networkGenre(name)
        return networks[name]
    }

    fun classify(program: Program, stationDefault: ProgramGenre?): ProgramGenre =
        classifications.getOrPut(Key(program.title, program.categories, program.flag, stationDefault)) {
            classifyPreparedGenre(
                tags.getOrPut(program.categories) { categoryWords(program.categories) },
                program.flag, program.title, normalizedTitle(program.title), stationDefault,
            ) { stationGenre(program.title) }
        }
}

private fun classifyPreparedGenre(
    tags: Set<String>,
    flag: String?,
    title: String?,
    normalizedTitle: String,
    stationGenre: ProgramGenre?,
    titleNetworkGenre: () -> ProgramGenre?,
): ProgramGenre {
    fun has(vararg words: String): Boolean = words.any { it in tags }
    val titleOverride = TITLE_OVERRIDES[normalizedTitle]

    return when {
        // Unknown schedule placeholders are not actual airings with a known genre.
        title != null && normalizedTitle in EMPTY_LISTING_TITLES &&
            !has("movie", "movies", "film", "films") -> ProgramGenre.OTHER
        // A comedy or sports movie is still a movie. Generic Series never wins.
        has("movie", "movies", "film", "films") -> ProgramGenre.MOVIE
        has("paid", "shopping", "infomercial") || stationGenre == ProgramGenre.PAID -> ProgramGenre.PAID
        // Correct inconsistent episode metadata for verified exact titles.
        titleOverride != null -> titleOverride
        has("sports", "sport", "football", "baseball", "basketball", "hockey", "soccer",
            "tennis", "wrestling", "racing", "golf", "motorsports") -> ProgramGenre.SPORTS
        has("news", "weather", "newscast") -> ProgramGenre.NEWS
        has("religious", "religion", "faith") -> ProgramGenre.RELIGIOUS
        has("children", "kids", "childrens", "preschool") -> ProgramGenre.CHILDREN
        // Known non-fiction titles and specific formats outrank broad tags.
        has("game", "quiz", "gameshow") -> ProgramGenre.GAME_SHOW
        has("reality") || (has("true") && has("crime")) -> ProgramGenre.REALITY
        has("talk", "talkshow") -> ProgramGenre.TALK_SHOW
        has("comedy", "sitcom", "humor") -> ProgramGenre.COMEDY
        has("drama", "dramatic", "mystery", "thriller", "crime", "western", "action",
            "fiction", "sci", "fantasy", "romance") -> ProgramGenre.DRAMA
        has("animated", "animation", "cartoon") -> ProgramGenre.CHILDREN
        // True and Information are too broad to imply a documentary.
        has("documentary", "educational", "education", "science", "nature",
            "history", "travel", "food", "home", "health") -> ProgramGenre.FACTUAL
        has("interview") -> ProgramGenre.TALK_SHOW
        has("music", "variety") -> ProgramGenre.ENTERTAINMENT
        flag.equals("News", ignoreCase = true) -> ProgramGenre.NEWS
        normalizedTitle in GAME_SHOW_TITLES -> ProgramGenre.GAME_SHOW
        // Use network defaults only when more specific program data is absent.
        else -> titleNetworkGenre() ?: stationGenre
            ?: if (has("entertainment")) ProgramGenre.ENTERTAINMENT else ProgramGenre.OTHER
    }
}
