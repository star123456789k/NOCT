package com.prism.music.data.lyrics.roman

import com.atilika.kuromoji.dict.CharacterDefinitions
import com.atilika.kuromoji.dict.ConnectionCosts
import com.atilika.kuromoji.dict.InsertedDictionary
import com.atilika.kuromoji.dict.TokenInfoDictionary
import com.atilika.kuromoji.dict.UnknownDictionary
import com.atilika.kuromoji.ipadic.Token
import com.atilika.kuromoji.ipadic.Tokenizer
import com.atilika.kuromoji.trie.DoubleArrayTrie
import com.atilika.kuromoji.util.ResourceResolver
import java.io.File
import java.io.InputStream
import java.text.Normalizer

/**
 * Korean in Latin letters by the Revised Romanization (the official system, what K-pop romanized lyrics use), with
 * the sound changes between syllables it writes down: a final consonant carried onto the next syllable (사랑이 →
 * "sarang-i", 같이 → "gachi"), nasal (합니다 → "hamnida") and liquid (신라 → "silla") assimilation, and ㅎ's
 * aspiration (좋고 → "joko"). Words (between spaces) are romanized on their own, as the system does.
 */
object Hangul {
    private const val BASE = 0xAC00
    private val INITIALS = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"
    private val INITIAL_ROMAN = arrayOf("g", "kk", "n", "d", "tt", "r", "m", "b", "pp", "s", "ss", "", "j", "jj", "ch", "k", "t", "p", "h")
    private val MEDIAL_ROMAN = arrayOf("a", "ae", "ya", "yae", "eo", "e", "yeo", "ye", "o", "wa", "wae", "oe", "yo", "u", "wo", "we", "wi", "yu", "eu", "ui", "i")
    /** Final consonants by index (0 = none); compound ones as their two letters. */
    private val FINALS = arrayOf("", "ㄱ", "ㄲ", "ㄱㅅ", "ㄴ", "ㄴㅈ", "ㄴㅎ", "ㄷ", "ㄹ", "ㄹㄱ", "ㄹㅁ", "ㄹㅂ", "ㄹㅅ", "ㄹㅌ", "ㄹㅍ", "ㄹㅎ",
        "ㅁ", "ㅂ", "ㅂㅅ", "ㅅ", "ㅆ", "ㅇ", "ㅈ", "ㅊ", "ㅋ", "ㅌ", "ㅍ", "ㅎ")
    private const val I_VOWEL = 20 // ㅣ

    private data class Syllable(val initial: Char, val medial: Int, val final: String)

    private fun decompose(c: Char): Syllable? {
        val code = c.code - BASE
        if (code !in 0..11171) return null
        return Syllable(INITIALS[code / 588], (code % 588) / 28, FINALS[code % 28])
    }

    private fun initialRoman(c: Char) = INITIAL_ROMAN[INITIALS.indexOf(c)]

    /** How a final sounds when nothing (or a consonant) follows: one of k, n, t, l, m, p, ng. */
    private fun representative(f: String): String = when (f) {
        "" -> ""
        "ㄱ", "ㄲ", "ㅋ", "ㄱㅅ", "ㄹㄱ" -> "k"
        "ㄴ", "ㄴㅈ", "ㄴㅎ" -> "n"
        "ㄷ", "ㅅ", "ㅆ", "ㅈ", "ㅊ", "ㅌ", "ㅎ" -> "t"
        "ㄹ", "ㄹㅂ", "ㄹㅅ", "ㄹㅌ", "ㄹㅎ" -> "l"
        "ㅁ", "ㄹㅁ" -> "m"
        "ㅂ", "ㅍ", "ㅂㅅ", "ㄹㅍ" -> "p"
        "ㅇ" -> "ng"
        else -> ""
    }

    /**
     * The meeting of syllable a's final [f] and the next syllable's initial [i] (whose vowel is [nextMedial]):
     * what's written for the final, and for the next initial.
     */
    private fun boundary(f: String, i: Char, nextMedial: Int): Pair<String, String> {
        if (f.isEmpty()) return "" to initialRoman(i)
        val rep = representative(f)
        if (i == 'ㅇ') {
            // A vowel follows: the consonant moves over to start the next syllable.
            if (f == "ㅇ") return "ng" to ""
            if (f == "ㅎ") return "" to ""
            if (nextMedial == I_VOWEL && f == "ㄷ") return "" to "j"
            if (nextMedial == I_VOWEL && f == "ㅌ") return "" to "ch"
            if (f.length == 2) return when (f) {
                "ㄴㅎ" -> "" to "n"
                "ㄹㅎ" -> "" to "r"
                else -> (if (f[0] == 'ㄹ') "l" else representative(f[0].toString())) to initialRoman(f[1])
            }
            return "" to initialRoman(f[0])
        }
        if (i == 'ㅎ') return when (rep) {
            "k" -> "" to "k"
            "t" -> if (f == "ㅈ" || f == "ㅊ") "" to "ch" else "" to "t"
            "p" -> "" to "p"
            else -> rep to "h"
        }
        // ㅎ (alone or in ㄶ, ㅀ) before ㄱ ㄷ ㅈ: the pair is said aspirated.
        if (f.endsWith("ㅎ") && i in "ㄱㄷㅈ") {
            val left = when (f) { "ㄴㅎ" -> "n"; "ㄹㅎ" -> "l"; else -> "" }
            return left to when (i) { 'ㄱ' -> "k"; 'ㄷ' -> "t"; else -> "ch" }
        }
        // Nasalization: k t p before ㄴ ㅁ become ng n m (and before ㄹ, which then sounds as ㄴ).
        if (rep in setOf("k", "t", "p") && i in "ㄴㅁㄹ") {
            val nasal = when (rep) { "k" -> "ng"; "t" -> "n"; else -> "m" }
            return nasal to if (i == 'ㄹ') "n" else initialRoman(i)
        }
        // Liquids: ㄴ and ㄹ side by side are both l.
        if ((rep == "l" && i in "ㄴㄹ") || (rep == "n" && i == 'ㄹ')) return "l" to "l"
        if ((rep == "m" || rep == "ng") && i == 'ㄹ') return rep to "n"
        return rep to initialRoman(i)
    }

    /** Each character of [text] spelled out: a syllable's share of the romanization, anything else as it is. */
    fun pieces(text: String): List<String> {
        val out = MutableList(text.length) { text[it].toString() }
        var i = 0
        while (i < text.length) {
            if (decompose(text[i]) == null) { i++; continue }
            // A run of syllables with nothing between them: one word.
            var end = i
            while (end < text.length && decompose(text[end]) != null) end++
            val syl = (i until end).map { decompose(text[it])!! }
            val inits = Array(syl.size) { k -> if (k == 0) initialRoman(syl[0].initial) else "" }
            val finals = Array(syl.size) { "" }
            for (k in syl.indices) {
                if (k + 1 < syl.size) {
                    val (f, next) = boundary(syl[k].final, syl[k + 1].initial, syl[k + 1].medial)
                    finals[k] = f
                    inits[k + 1] = next
                } else finals[k] = representative(syl[k].final)
            }
            for (k in syl.indices) out[i + k] = inits[k] + MEDIAL_ROMAN[syl[k].medial] + finals[k]
            i = end
        }
        return out
    }

    fun romanize(text: String): String = pieces(text).joinToString("")

    fun isHangul(c: Char) = decompose(c) != null
}

// ============================================================================ Japanese.kt

/**
 * Japanese with kanji, in Latin letters: Kuromoji splits each line into words and gives every word its reading,
 * which [Kana] then spells out in Hepburn, with the particles said as they're said (は "wa", へ "e", を "o") and a space
 * between words ("君の名は" → "kimi no na wa").
 */
class Japanese private constructor(private val tokenizer: Tokenizer) {
    /**
     * Each character of [text] spelled out: a word's whole reading on its first character (with a space before it when
     * it starts a new word), nothing on the rest.
     */
    fun pieces(text: String): List<String> {
        val out = MutableList(text.length) { text[it].toString() }
        val tokens = tokenizer.tokenize(text)
        var first = true
        // A word whose reading ends in っ (だっ, 分かっ) doubles the consonant of the next one: "datta", "wakatta".
        var doubling = false
        for (t in tokens) {
            val at = t.position
            val len = t.surface.length
            if (at < 0 || at + len > text.length) continue
            if (t.surface.isBlank()) { first = true; doubling = false; continue }
            var roman = romaji(t)
            // Not Japanese (Latin words, digits, punctuation) stays as written.
            if (roman == null) { first = t.surface.last().isWhitespace(); doubling = false; continue }
            if (doubling && roman.isNotEmpty()) roman = when {
                roman.startsWith("ch") -> "t$roman"
                roman.first() in "aeiou" -> roman
                else -> roman.first() + roman
            }
            doubling = reading(t).endsWith('ッ')
            val joins = !first && attaches(t)
            out[at] = (if (!first && !joins && !text[at - 1].isWhitespace()) " " else "") + roman
            for (k in 1 until len) out[at + k] = ""
            first = false
        }
        return out
    }

    fun romanize(text: String): String = pieces(text).joinToString("")

    /** The word's reading spelled out, or null when it isn't Japanese. */
    private fun romaji(t: Token): String? {
        if (t.surface.none { Kana.isKana(it) || Character.isIdeographic(it.code) || it == 'ー' || it == '々' }) return null
        // Particles are written as they're said.
        if (t.partOfSpeechLevel1 == "助詞") when (t.surface) {
            "は" -> return "wa"
            "へ" -> return "e"
            "を" -> return "o"
        }
        return Kana.romanize(reading(t)).lowercase()
    }

    private fun reading(t: Token): String = Kana.toKatakana(t.reading.takeIf { it.isNotBlank() && it != "*" } ?: t.surface)

    /** Words that are said joined to the one before (verb endings, auxiliaries, suffixes): "mite", "aishiteru". */
    private fun attaches(t: Token): Boolean =
        t.partOfSpeechLevel1 == "助動詞" ||
            (t.partOfSpeechLevel1 == "助詞" && t.partOfSpeechLevel2 == "接続助詞") ||
            t.partOfSpeechLevel2 == "接尾"

    companion object {
        /**
         * Words IPADIC reads the way they're written in a list rather than as they're sung (二人 as "ni nin"): read
         * as songs say them. Kuromoji's user dictionary format: surface, segmentation, reading, part of speech.
         */
        private val LYRIC_WORDS = listOf(
            "二人" to "フタリ", "一人" to "ヒトリ", "一人きり" to "ヒトリキリ", "二人きり" to "フタリキリ", "今日" to "キョウ",
            "明日" to "アシタ", "昨日" to "キノウ", "大人" to "オトナ", "一日" to "イチニチ", "今夜" to "コンヤ",
            "永遠" to "エイエン", "運命" to "ウンメイ", "世界" to "セカイ", "未来" to "ミライ", "心" to "ココロ",
            "涙" to "ナミダ", "笑顔" to "エガオ", "一緒" to "イッショ", "宇宙" to "ウチュウ", "何処" to "ドコ", "何故" to "ナゼ",
        )

        private fun userDictionary() = LYRIC_WORDS.joinToString("\n") { (w, r) -> "$w,$w,$r,カスタム名詞" }.byteInputStream()

        /** A reader over IPADIC from [dir] (unpacked by [com.prism.music.data.ModelStore]). Takes a second or two. */
        fun load(dir: File): Japanese = Japanese((FromFiles(dir).userDictionary(userDictionary()) as Tokenizer.Builder).build())

        /** A reader over the dictionary inside Kuromoji's own jar (tests on the PC have it; the APK leaves it out). */
        fun bundled(): Japanese = Japanese((Tokenizer.Builder().userDictionary(userDictionary()) as Tokenizer.Builder).build())
    }

    /** Kuromoji's IPADIC tokenizer, reading its dictionary files from a folder instead of from its own jar. */
    private class FromFiles(private val dir: File) : Tokenizer.Builder() {
        override fun loadDictionaries() {
            // Kuromoji's own defaults for IPADIC (they only matter in its search modes).
            penalties = arrayListOf(2, 3000, 7, 1700)
            resolver = ResourceResolver { name -> File(dir, name).inputStream().buffered() as InputStream }
            doubleArrayTrie = DoubleArrayTrie.newInstance(resolver)
            connectionCosts = ConnectionCosts.newInstance(resolver)
            tokenInfoDictionary = TokenInfoDictionary.newInstance(resolver)
            characterDefinitions = CharacterDefinitions.newInstance(resolver)
            unknownDictionary = UnknownDictionary.newInstance(resolver, characterDefinitions, totalFeatures)
            insertedDictionary = InsertedDictionary(totalFeatures)
        }
    }
}

// ============================================================================ JapaneseKanji.kt

/**
 * Chinese-made lyric sources (KuGou, NetEase) often write a Japanese song's kanji in simplified Chinese forms: 强 for 強,
 * 悬 for 懸 (#370). The Japanese dictionary doesn't know those, and Google reads them in pinyin even when told the text is
 * Japanese ("qiáng" in the middle of a Japanese line). So for a Japanese song they're put back to the Japanese kanji
 * before anything reads them. Only the spelling uses this: the lyrics on screen stay as the source wrote them.
 *
 * One character for one, so a karaoke line's word timings stay lined up. Only forms Japanese doesn't use itself are here
 * (机, 叶 or 云 are ordinary Japanese, and stay): `JapaneseKanjiTest` checks each against the dictionary.
 */
object JapaneseKanji {
    /** Pairs: the simplified form, then the Japanese one. */
    private const val PAIRS =
        "爱愛袄襖罢罷摆擺败敗颁頒办弁帮幇报報贝貝备備笔筆币幣毕畢闭閉边辺变変标標别別宾賓饼餅补補财財仓倉层層产産长長偿償场場车車彻徹尘塵陈陳" +
        "惩懲迟遅筹籌处処传伝疮瘡闯闖创創词詞从従聪聡丛叢窜竄错錯达達带帯贷貸单単导導邓鄧敌敵递逓电電钓釣调調谍諜叠畳顶頂订訂东東动動冻凍栋棟" +
        "读読赌賭锻鍛对対队隊吨噸夺奪恶悪尔爾儿児发発罚罰阀閥飞飛废廃费費坟墳奋奮粪糞风風丰豊凤鳳肤膚妇婦负負赋賦缚縛该該盖蓋赶趕冈岡刚剛钢鋼" +
        "纲綱岗崗个個给給巩鞏贡貢沟溝构構购購顾顧关関观観馆館惯慣贯貫广広归帰龟亀规規轨軌贵貴过過韩韓汉漢贺賀鹤鶴红紅护護话話华華怀懐坏壊欢歓" +
        "环環还還缓緩唤喚换換挥揮辉輝绘絵贿賄获獲货貨祸禍击撃鸡鶏积積极極际際继継纪紀绩績济済挤擠剂剤记記级級价価驾駕坚堅监監见見键鍵舰艦剑剣" +
        "荐薦渐漸鉴鑑奖奨讲講酱醤胶膠骄驕娇嬌矫矯较較阶階节節杰傑洁潔结結诫誡紧緊谨謹进進惊驚经経竞競镜鏡举挙剧劇卷巻决決绝絶觉覚军軍开開凯凱" +
        "壳殻课課垦墾恳懇库庫夸誇块塊矿鉱亏虧扩拡阔闊蜡蝋赖頼兰蘭栏欄烂爛览覧滥濫劳労乐楽垒塁类類离離丽麗厉厲历歴隶隷帘簾联連炼錬练練" +
        "粮糧两両谅諒疗療辽遼猎猟临臨邻隣灵霊龄齢岭嶺领領刘劉龙竜笼籠聋聾卢盧虏虜鲁魯录録陆陸驴驢吕呂虑慮滤濾绿緑伦倫论論轮輪罗羅逻邏络絡骆駱" +
        "妈媽吗嗎马馬码碼骂罵买買卖売迈邁满満贸貿门門闷悶们們梦夢谜謎绵綿庙廟灭滅鸣鳴铭銘谋謀亩畝纳納难難恼悩脑脳闹鬧腻膩鸟鳥宁寧农農浓濃诺諾" +
        "呕嘔盘盤赔賠喷噴鹏鵬骗騙飘飄频頻贫貧苹蘋凭憑评評仆僕扑撲谱譜铺舗齐斉骑騎岂豈启啓气気弃棄迁遷牵牽铅鉛谦謙钱銭枪槍墙墻蔷薔强強抢搶桥橋" +
        "乔喬侨僑亲親轻軽倾傾庆慶穷窮琼瓊驱駆趋趨权権劝勧确確让譲扰擾热熱认認荣栄软軟锐鋭润潤萨薩赛賽伞傘丧喪扫掃涩渋杀殺纱紗筛篩闪閃伤傷赏賞" +
        "烧焼绍紹舍舎摄摂设設绅紳审審肾腎绳縄圣聖胜勝师師诗詩狮獅时時实実识識驶駛势勢适適释釈饰飾视視试試兽獣书書输輸树樹竖竪术術帅帥谁誰顺順" +
        "说説硕碩丝糸饲飼颂頌诵誦讼訟苏蘇诉訴肃粛虽雖岁歳孙孫损損缩縮琐瑣锁鎖态態摊攤滩灘谈談叹嘆坛壇昙曇汤湯涛濤讨討腾騰题題铁鉄厅庁听聴头頭" +
        "图図团団涂塗颓頽驮駄弯彎网網为為违違围囲伟偉纬緯卫衛谓謂闻聞稳穏问問无無务務雾霧误誤吴呉戏戯细細虾蝦吓嚇鲜鮮闲閑贤賢显顕险険现現县県" +
        "宪憲线線乡郷详詳响響项項协協胁脅泻瀉谢謝兴興绣繍须須许許续続绪緒选選悬懸寻尋训訓讯訊压圧鸦鴉亚亜严厳盐塩颜顔验験厌厭艳艶阳陽养養" +
        "样様谣謡药薬爷爺页頁业業仪儀遗遺忆憶亿億义義议議异異译訳阴陰银銀饮飲隐隠应応婴嬰鹰鷹营営蝇蠅赢贏颖穎优優忧憂犹猶邮郵鱼魚渔漁语語狱獄" +
        "预予员員园園远遠约約跃躍阅閲运運杂雑灾災载載赃贓脏臓凿鑿枣棗责責则則泽沢贼賊增増赠贈轧軋闸閘诈詐斋斎债債战戦张張涨漲帐帳账帳胀脹" +
        "赵趙这這针針侦偵贞貞诊診阵陣镇鎮证証织織职職执執纸紙挚摯质質钟鐘终終种種肿腫众衆轴軸皱皺骤驟诸諸烛燭贮貯铸鋳专専转転赚賺妆粧" +
        "资資总総纵縦组組钻鑽醉酔间間纯純缘縁编編铃鈴饭飯饿餓饱飽驻駐请請辈輩连連逊遜郑鄭顿頓颗顆颈頸鲸鯨鸭鴨齿歯圆円够夠夹挟娱娯宠寵宽寛岛島" +
        "弹弾户戸扬揚抚撫拟擬拥擁择択挡擋摇揺旷曠晓暁晕暈暂暫杨楊枫楓检検毁毀浊濁测測渊淵滚滾烦煩玛瑪畅暢疯瘋瘫癱癫癲础礎简簡纠糾纷紛纺紡纽紐" +
        "绕繞统統维維绽綻缠纏羡羨习習翘翹耸聳肠腸脸臉舆輿艰艱艺芸莹瑩萤蛍蓝藍蚀蝕计計讶訝诚誠诞誕询詢诱誘贴貼赐賜赞賛轰轟辑輯辩弁迹跡酿醸" +
        "钉釘链鏈销銷锅鍋锡錫锦錦锋鋒阁閣韵韻顽頑颇頗额額颤顫饥飢驯馴驰馳骚騒仅僅伪偽佣傭侣侶侧側俩倆储儲兑兌兹茲况況净浄减減勋勲呐吶呜嗚咏詠" +
        "咙嚨哑唖哗嘩啸嘯坝壩坠墜垫墊宫宮屿嶼崭嶄庐廬悯憫惭慚愤憤懒懶忏懺狈狽劲勁烫燙袜襪"

    private val toJapanese: Map<Char, Char> by lazy {
        HashMap<Char, Char>(PAIRS.length).apply { for (i in PAIRS.indices step 2) put(PAIRS[i], PAIRS[i + 1]) }
    }

    /** The pairs, for its test. */
    internal val pairs: Map<Char, Char> get() = toJapanese

    /** [text] with the Chinese forms put back to Japanese kanji: the same length, every character in its place. */
    fun fromChinese(text: String): String {
        if (text.none { it in toJapanese }) return text
        return String(CharArray(text.length) { toJapanese[text[it]] ?: text[it] })
    }
}

// ============================================================================ Kana.kt

/**
 * Japanese kana in Latin letters (Hepburn): digraphs (きゃ → "kya", しゅ → "shu"), the small っ doubling the next
 * consonant (きって → "kitte", まっちゃ → "matcha"), ー lengthening the vowel before it (コーヒー → "koohii"),
 * and the newer katakana pairs (ファ → "fa", ティ → "ti").
 */
object Kana {
    private val BASIC = mapOf(
        'ア' to "a", 'イ' to "i", 'ウ' to "u", 'エ' to "e", 'オ' to "o",
        'カ' to "ka", 'キ' to "ki", 'ク' to "ku", 'ケ' to "ke", 'コ' to "ko",
        'サ' to "sa", 'シ' to "shi", 'ス' to "su", 'セ' to "se", 'ソ' to "so",
        'タ' to "ta", 'チ' to "chi", 'ツ' to "tsu", 'テ' to "te", 'ト' to "to",
        'ナ' to "na", 'ニ' to "ni", 'ヌ' to "nu", 'ネ' to "ne", 'ノ' to "no",
        'ハ' to "ha", 'ヒ' to "hi", 'フ' to "fu", 'ヘ' to "he", 'ホ' to "ho",
        'マ' to "ma", 'ミ' to "mi", 'ム' to "mu", 'メ' to "me", 'モ' to "mo",
        'ヤ' to "ya", 'ユ' to "yu", 'ヨ' to "yo",
        'ラ' to "ra", 'リ' to "ri", 'ル' to "ru", 'レ' to "re", 'ロ' to "ro",
        'ワ' to "wa", 'ヰ' to "i", 'ヱ' to "e", 'ヲ' to "o", 'ン' to "n",
        'ガ' to "ga", 'ギ' to "gi", 'グ' to "gu", 'ゲ' to "ge", 'ゴ' to "go",
        'ザ' to "za", 'ジ' to "ji", 'ズ' to "zu", 'ゼ' to "ze", 'ゾ' to "zo",
        'ダ' to "da", 'ヂ' to "ji", 'ヅ' to "zu", 'デ' to "de", 'ド' to "do",
        'バ' to "ba", 'ビ' to "bi", 'ブ' to "bu", 'ベ' to "be", 'ボ' to "bo",
        'パ' to "pa", 'ピ' to "pi", 'プ' to "pu", 'ペ' to "pe", 'ポ' to "po",
        'ヴ' to "vu", 'ァ' to "a", 'ィ' to "i", 'ゥ' to "u", 'ェ' to "e", 'ォ' to "o",
        'ャ' to "ya", 'ュ' to "yu", 'ョ' to "yo", 'ヮ' to "wa", 'ヵ' to "ka", 'ヶ' to "ke",
    )
    private val SMALL_Y = mapOf('ャ' to "a", 'ュ' to "u", 'ョ' to "o")
    private val PAIRS = mapOf(
        "ファ" to "fa", "フィ" to "fi", "フェ" to "fe", "フォ" to "fo", "ティ" to "ti", "ディ" to "di", "トゥ" to "tu",
        "ドゥ" to "du", "ウィ" to "wi", "ウェ" to "we", "ウォ" to "wo", "ヴァ" to "va", "ヴィ" to "vi", "ヴェ" to "ve",
        "ヴォ" to "vo", "シェ" to "she", "ジェ" to "je", "チェ" to "che", "ツァ" to "tsa", "ツェ" to "tse", "ツォ" to "tso",
        "テュ" to "tyu", "デュ" to "dyu", "フュ" to "fyu",
    )

    /** Hiragana to katakana (the table is in katakana). */
    fun toKatakana(s: String): String = buildString {
        for (c in s) append(if (c.code in 0x3041..0x3096) (c.code + 0x60).toChar() else c)
    }

    fun isKana(c: Char) = c.code in 0x3041..0x30FF

    /**
     * Each character of [text] spelled out (a digraph's whole spelling on its first kana, nothing on the small one);
     * anything that isn't kana stays as it is.
     */
    fun pieces(text: String): List<String> {
        val k = toKatakana(text)
        val out = MutableList(k.length) { text[it].toString() }
        var i = 0
        while (i < k.length) {
            val c = k[i]
            if (!isKana(text[i]) && c != 'ー') { i++; continue }
            val next = k.getOrNull(i + 1)
            val pair = next?.let { PAIRS["$c$it"] }
            when {
                c == 'ー' -> {
                    // The vowel before it, again.
                    val before = (i - 1 downTo 0).map { out[it] }.firstOrNull { it.isNotEmpty() }
                    out[i] = before?.lastOrNull { it in "aeiou" }?.toString() ?: ""
                }
                c == 'ッ' -> out[i] = "" // filled in below, once the next syllable is known
                pair != null -> { out[i] = pair; out[i + 1] = ""; i++ }
                next != null && next in SMALL_Y && BASIC[c]?.endsWith("i") == true && c != 'イ' -> {
                    val base = BASIC.getValue(c)
                    out[i] = when (base) {
                        "shi" -> "sh" + SMALL_Y.getValue(next)
                        "chi" -> "ch" + SMALL_Y.getValue(next)
                        "ji" -> "j" + SMALL_Y.getValue(next)
                        else -> base.dropLast(1) + "y" + SMALL_Y.getValue(next)
                    }
                    out[i + 1] = ""
                    i++
                }
                else -> BASIC[c]?.let { out[i] = it }
            }
            i++
        }
        // っ doubles the consonant that follows it ("tch" before ch).
        for (j in k.indices) if (k[j] == 'ッ') {
            val after = (j + 1 until k.length).map { out[it] }.firstOrNull { it.isNotEmpty() }
            out[j] = when {
                after == null -> ""
                after.startsWith("ch") -> "t"
                after.first() in "aeiou" -> ""
                else -> after.first().toString()
            }
        }
        return out
    }

    fun romanize(text: String): String = pieces(text).joinToString("")
}

// ============================================================================ Scripts.kt

/** The writing systems lyrics come in that Prism can spell out in Latin letters. */
enum class Script {
    LATIN, HANGUL, KANA, HAN, CYRILLIC, GREEK, ARABIC, HEBREW, DEVANAGARI, BENGALI, GURMUKHI, GUJARATI, TAMIL,
    TELUGU, KANNADA, MALAYALAM, THAI, GEORGIAN, ARMENIAN, OTHER;

    companion object {
        fun of(c: Char): Script? {
            val cp = c.code
            return when {
                c.isWhitespace() || !c.isLetter() && !Character.isIdeographic(cp) && cp !in 0x3040..0x30FF -> null
                cp < 0x0250 -> LATIN
                cp in 0x1E00..0x1EFF -> LATIN
                cp in 0xAC00..0xD7A3 || cp in 0x1100..0x11FF || cp in 0x3130..0x318F -> HANGUL
                cp in 0x3040..0x30FF || cp in 0x31F0..0x31FF || cp in 0xFF66..0xFF9F -> KANA
                // 々 (repeat the kanji before: 日々), 〆 and 〻 aren't "ideographs" to Unicode, but they're kanji in use.
                cp == 0x3005 || cp == 0x3006 || cp == 0x303B -> HAN
                Character.isIdeographic(cp) || cp in 0x3400..0x4DBF || cp in 0x4E00..0x9FFF || cp in 0xF900..0xFAFF -> HAN
                cp in 0x0400..0x052F -> CYRILLIC
                cp in 0x0370..0x03FF || cp in 0x1F00..0x1FFF -> GREEK
                cp in 0x0600..0x06FF || cp in 0x0750..0x077F || cp in 0xFB50..0xFDFF || cp in 0xFE70..0xFEFF -> ARABIC
                cp in 0x0590..0x05FF -> HEBREW
                cp in 0x0900..0x097F -> DEVANAGARI
                cp in 0x0980..0x09FF -> BENGALI
                cp in 0x0A00..0x0A7F -> GURMUKHI
                cp in 0x0A80..0x0AFF -> GUJARATI
                cp in 0x0B80..0x0BFF -> TAMIL
                cp in 0x0C00..0x0C7F -> TELUGU
                cp in 0x0C80..0x0CFF -> KANNADA
                cp in 0x0D00..0x0D7F -> MALAYALAM
                cp in 0x0E00..0x0E7F -> THAI
                cp in 0x10A0..0x10FF -> GEORGIAN
                cp in 0x0530..0x058F -> ARMENIAN
                else -> OTHER
            }
        }

        /** The non-Latin scripts in [text] (empty for a line already in Latin letters). */
        fun foreignIn(text: String): Set<Script> = text.mapNotNullTo(HashSet()) { of(it) }.apply { remove(LATIN) }

        /**
         * The scripts a reader of the phone's language reads without help, so their lyrics aren't spelled out by
         * default (a Korean phone isn't shown Korean in Latin letters).
         */
        fun native(language: String): Set<Script> = when (language) {
            "ko" -> setOf(HANGUL)
            "ja" -> setOf(KANA, HAN)
            "zh" -> setOf(HAN)
            "ru", "uk", "be", "bg", "sr", "mk", "kk", "ky", "mn", "tg" -> setOf(CYRILLIC)
            "el" -> setOf(GREEK)
            "ar", "fa", "ur", "ps" -> setOf(ARABIC)
            "he", "iw", "yi" -> setOf(HEBREW)
            "hi", "mr", "ne", "sa" -> setOf(DEVANAGARI)
            "bn", "as" -> setOf(BENGALI)
            "pa" -> setOf(GURMUKHI)
            "gu" -> setOf(GUJARATI)
            "ta" -> setOf(TAMIL)
            "te" -> setOf(TELUGU)
            "kn" -> setOf(KANNADA)
            "ml" -> setOf(MALAYALAM)
            "th" -> setOf(THAI)
            "ka" -> setOf(GEORGIAN)
            "hy" -> setOf(ARMENIAN)
            else -> emptySet()
        }
    }
}

/** Accents and marks taken off (ISO-style transliterations are full of them): "mērē" → "mere". */
fun plainLatin(s: String): String =
    Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        .replace('ʼ', '\'').replace('ʻ', '\'').replace('ʹ', '\'').replace('ʺ', '"')

/** Cyrillic in Latin letters, the way songs' fans write it ("Я тебя люблю" → "Ya tebya lyublyu"). */
object Cyrillic {
    private val map = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ё' to "yo", 'ж' to "zh", 'з' to "z",
        'и' to "i", 'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r",
        'с' to "s", 'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "kh", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh",
        'щ' to "shch", 'ъ' to "", 'ы' to "y", 'ь' to "", 'э' to "e", 'ю' to "yu", 'я' to "ya",
        // Ukrainian, Belarusian, Serbian, Macedonian, Kazakh
        'і' to "i", 'ї' to "yi", 'є' to "ye", 'ґ' to "g", 'ў' to "w", 'ђ' to "dj", 'ј' to "j", 'љ' to "lj", 'њ' to "nj",
        'ћ' to "c", 'џ' to "dz", 'ѓ' to "gj", 'ќ' to "kj", 'ѕ' to "dz", 'ә' to "a", 'ғ' to "gh", 'қ' to "q",
        'ң' to "ng", 'ө' to "o", 'ұ' to "u", 'ү' to "u", 'һ' to "h",
    )
    private val vowels = "аеёиоуыэюяіїє".toSet()

    /** Each character of [text] spelled out; anything that isn't Cyrillic stays as it is. */
    fun pieces(text: String): List<String> = text.mapIndexed { i, ch ->
        val lower = ch.lowercaseChar()
        val prev = text.getOrNull(i - 1)?.lowercaseChar()
        var r = map[lower] ?: return@mapIndexed ch.toString()
        // "е" is "ye" at the start of a word and after a vowel or a hard/soft sign, as it sounds.
        if (lower == 'е' && (prev == null || !prev.isLetter() || prev in vowels || prev == 'ъ' || prev == 'ь')) r = "ye"
        if (ch.isUpperCase() && r.isNotEmpty()) r.replaceFirstChar { it.uppercaseChar() } else r
    }

    fun romanize(text: String): String = pieces(text).joinToString("")
}

/** Greek in Latin letters (after ELOT 743, simplified): "Σ' αγαπώ" → "S' agapo". */
object Greek {
    private val pairs = listOf("ου" to "ou", "αυ" to "av", "ευ" to "ev", "ηυ" to "iv", "αι" to "ai", "ει" to "ei", "οι" to "oi",
        "γγ" to "ng", "γκ" to "gk", "γξ" to "nx", "γχ" to "nch", "μπ" to "mp", "ντ" to "nt", "τσ" to "ts", "τζ" to "tz")
    private val map = mapOf(
        'α' to "a", 'β' to "v", 'γ' to "g", 'δ' to "d", 'ε' to "e", 'ζ' to "z", 'η' to "i", 'θ' to "th", 'ι' to "i",
        'κ' to "k", 'λ' to "l", 'μ' to "m", 'ν' to "n", 'ξ' to "x", 'ο' to "o", 'π' to "p", 'ρ' to "r", 'σ' to "s",
        'ς' to "s", 'τ' to "t", 'υ' to "y", 'φ' to "f", 'χ' to "ch", 'ψ' to "ps", 'ω' to "o",
    )

    /** Each character of [text] spelled out (a letter pair's spelling on its first letter); the rest as it is. */
    fun pieces(text: String): List<String> {
        val out = MutableList(text.length) { text[it].toString() }
        // Accents come off letter by letter, so the pieces stay lined up with [text].
        val plain = text.map { Normalizer.normalize(it.toString(), Normalizer.Form.NFD).firstOrNull() ?: it }.joinToString("")
        var i = 0
        while (i < plain.length) {
            val ch = plain[i]
            val two = plain.substring(i, minOf(i + 2, plain.length)).lowercase()
            val pair = pairs.firstOrNull { it.first == two }
            val r = pair?.second ?: map[ch.lowercaseChar()]
            if (r == null) { i++; continue }
            out[i] = if (ch.isUpperCase()) r.replaceFirstChar { it.uppercaseChar() } else r
            if (pair != null) { out[i + 1] = ""; i += 2 } else i++
        }
        // Greek combining accents (written as separate marks) take no room.
        for (k in out.indices) if (Character.getType(text[k]) == Character.NON_SPACING_MARK.toInt()) out[k] = ""
        return out
    }

    fun romanize(text: String): String = pieces(text).joinToString("")
}
