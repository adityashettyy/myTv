package com.mytv.tv.adblock

/**
 * Ad-block engine that understands the Adblock Plus / uBlock Origin filter syntax:
 *  - network rules (||host^, anchors, wildcards, /regex/, @@exceptions, $options)
 *  - element hiding (##, #@#, :style(), :remove())
 *  - uBO scriptlet injection (##+js(...)), executed by assets/js/bootstrap.js
 *  - !#if / !#else / !#endif preprocessor directives used by the uBO lists
 *
 * The engine is immutable once built, so it can be read from any thread.
 */
class FilterEngine private constructor() {

    // ---------------------------------------------------------------- network
    private val blockHost = HashMap<String, MutableList<NetworkRule>>()
    private val blockToken = HashMap<String, MutableList<NetworkRule>>()
    private val blockGeneric = ArrayList<NetworkRule>()
    private val allowHost = HashMap<String, MutableList<NetworkRule>>()
    private val allowToken = HashMap<String, MutableList<NetworkRule>>()
    private val allowGeneric = ArrayList<NetworkRule>()
    private val pageExceptions = ArrayList<PageException>()

    // ---------------------------------------------------------------- cosmetic
    private val hideSpecific = HashMap<String, MutableList<CosmeticRule>>()
    private val hideGenericByKey = HashMap<String, MutableList<CosmeticRule>>()
    private val hideExceptions = HashMap<String, MutableSet<String>>()
    private val scriptletRules = HashMap<String, MutableList<ScriptletRule>>()
    private val scriptletExceptions = HashMap<String, MutableSet<String>>()

    var networkRuleCount = 0
        private set
    var cosmeticRuleCount = 0
        private set
    var scriptletRuleCount = 0
        private set

    // =================================================================== queries

    /** Returns a block decision for a sub-resource request, or null to let it through. */
    fun matchRequest(url: String, pageHost: String, type: Int): BlockResult? {
        val lower = url.lowercase()
        val host = Domains.hostOf(lower)
        if (host.isEmpty()) return null
        val ctx = RequestContext(url, lower, host, pageHost, type, Domains.isThirdParty(host, pageHost))
        val block = scan(blockHost, blockToken, blockGeneric, ctx, false) ?: return null
        if (block.important) return BlockResult(block.redirect)
        if (scan(allowHost, allowToken, allowGeneric, ctx, false) == null) return BlockResult(block.redirect)
        val important = scan(blockHost, blockToken, blockGeneric, ctx, true) ?: return null
        return BlockResult(important.redirect)
    }

    /** Page-level exception flags ($document, $elemhide, $generichide, $specifichide). */
    fun pageFlags(pageUrl: String): Int {
        if (pageExceptions.isEmpty()) return 0
        val lower = pageUrl.lowercase()
        val host = Domains.hostOf(lower)
        if (host.isEmpty()) return 0
        val ctx = RequestContext(pageUrl, lower, host, host, ResType.DOCUMENT, false)
        var flags = 0
        for (pe in pageExceptions) {
            if (flags and pe.flags == pe.flags) continue
            if (pe.rule.matches(ctx)) flags = flags or pe.flags
        }
        return flags
    }

    fun cosmetics(host: String, flags: Int): CosmeticResult {
        val keys = hostKeys(host)
        val exceptions = exceptionSet(keys)
        val css = StringBuilder()
        if (flags and (PageFlag.ELEMHIDE or PageFlag.SPECIFICHIDE) == 0) {
            val seen = HashSet<String>()
            for (k in keys) {
                val list = hideSpecific[k] ?: continue
                for (r in list) {
                    if (r.selector in exceptions) continue
                    if (r.exclude != null && excluded(r.exclude, host)) continue
                    if (!seen.add(r.selector + (r.style ?: ""))) continue
                    appendRule(css, r)
                }
            }
        }

        val scriptlets = ArrayList<ScriptletRule>()
        val sExc = HashSet<String>()
        scriptletExceptions[""]?.let { sExc.addAll(it) }
        for (k in keys) scriptletExceptions[k]?.let { sExc.addAll(it) }
        if ("*" !in sExc) {
            val seen = HashSet<String>()
            val all = ArrayList<String>(keys.size + 1)
            all.addAll(keys)
            all.add("")
            for (k in all) {
                val list = scriptletRules[k] ?: continue
                for (r in list) {
                    if (r.key in sExc) continue
                    if (r.exclude != null && excluded(r.exclude, host)) continue
                    if (seen.add(r.key)) scriptlets.add(r)
                }
            }
        }
        val genericAllowed = flags and (PageFlag.ELEMHIDE or PageFlag.GENERICHIDE) == 0
        return CosmeticResult(css.toString(), scriptlets, genericAllowed)
    }

    /** CSS for generic (domain-less) hiding rules whose leading .class / #id was seen on the page. */
    fun genericCss(host: String, seenKeys: List<String>): String {
        if (hideGenericByKey.isEmpty()) return ""
        val exceptions = exceptionSet(hostKeys(host))
        val sb = StringBuilder()
        for (k in seenKeys) {
            val list = hideGenericByKey[k] ?: continue
            for (r in list) {
                if (r.selector in exceptions) continue
                if (r.exclude != null && excluded(r.exclude, host)) continue
                appendRule(sb, r)
            }
        }
        return sb.toString()
    }

    private fun hostKeys(host: String): List<String> =
        if (host.isEmpty()) emptyList() else Domains.suffixes(host) + Domains.entityKeys(host)

    private fun exceptionSet(keys: List<String>): Set<String> {
        val out = HashSet<String>()
        hideExceptions[""]?.let { out.addAll(it) }
        for (k in keys) hideExceptions[k]?.let { out.addAll(it) }
        return out
    }

    private fun excluded(exclude: Array<String>, host: String) = exclude.any { Domains.matches(host, it) }

    private fun appendRule(sb: StringBuilder, r: CosmeticRule) {
        // One rule per selector: a single invalid selector must not void the others.
        sb.append(r.selector)
        if (r.style == null) sb.append("{display:none!important}\n") else sb.append('{').append(r.style).append("}\n")
    }

    private fun scan(
        hostMap: HashMap<String, MutableList<NetworkRule>>,
        tokenMap: HashMap<String, MutableList<NetworkRule>>,
        generic: List<NetworkRule>,
        ctx: RequestContext,
        importantOnly: Boolean,
    ): NetworkRule? {
        var h = ctx.requestHost
        while (h.isNotEmpty()) {
            val list = hostMap[h]
            if (list != null) for (r in list) if ((!importantOnly || r.important) && r.matches(ctx)) return r
            val dot = h.indexOf('.')
            if (dot < 0) break
            h = h.substring(dot + 1)
        }
        for (t in ctx.tokens) {
            val list = tokenMap[t] ?: continue
            for (r in list) if ((!importantOnly || r.important) && r.matches(ctx)) return r
        }
        for (r in generic) if ((!importantOnly || r.important) && r.matches(ctx)) return r
        return null
    }

    // =================================================================== parsing

    private fun addLine(line: String) {
        if (line[0] == '#' && !(line.startsWith("##") || line.startsWith("#@#") || line.startsWith("#?#") ||
                line.startsWith("#@?#") || line.startsWith("#$#") || line.startsWith("#@$#") || line.startsWith("#%#"))
        ) return // hosts-file style comment
        if (line.contains("$$") || line.contains("$@$")) return // HTML filtering, unsupported

        if (line[0] == '0' || line[0] == '1') {
            val m = HOSTS_RE.find(line)
            if (m != null) {
                val h = m.groupValues[1].lowercase()
                if (h != "localhost" && h != "0.0.0.0" && h.contains('.')) addNetwork("||$h^")
                return
            }
        }

        val sep = findCosmeticSeparator(line)
        if (sep != null) {
            val (idx, s) = sep
            val domains = line.substring(0, idx)
            if (!isDomainList(domains)) return
            when (s) {
                "##" -> addHide(domains, line.substring(idx + 2), false)
                "#@#" -> addHide(domains, line.substring(idx + 3), true)
                else -> return // procedural / ABP snippets / AdGuard JS: unsupported
            }
            return
        }
        addNetwork(line)
    }

    private fun addHide(domains: String, body0: String, exception: Boolean) {
        val body = body0.trim()
        if (body.isEmpty()) return
        if (body.startsWith("+js(") && body.endsWith(")")) {
            addScriptlet(domains, body.substring(4, body.length - 1).trim(), exception)
            return
        }
        if (body.startsWith("^")) return
        var selector = body
        var style: String? = null
        if (selector.endsWith(":remove()")) {
            selector = selector.removeSuffix(":remove()")
        } else {
            val si = selector.lastIndexOf(":style(")
            if (si > 0 && selector.endsWith(")")) {
                style = selector.substring(si + 7, selector.length - 1).trim()
                selector = selector.substring(0, si)
            }
        }
        selector = selector.trim()
        if (selector.isEmpty()) return
        if (PROCEDURAL.any { selector.contains(it) }) return
        if (selector.contains('{') || selector.contains('}')) return
        if (style != null && (style.contains('{') || style.contains('}') || style.contains("url(", true))) return

        val (inc, exc) = splitDomains(domains)
        if (exception) {
            if (inc.isEmpty()) hideExceptions.getOrPut("") { HashSet() }.add(selector)
            else for (d in inc) hideExceptions.getOrPut(d) { HashSet() }.add(selector)
            return
        }
        val rule = CosmeticRule(selector, style, exc)
        if (inc.isEmpty()) {
            val key = genericKey(selector) ?: return // complex generic selectors are skipped (too costly on TV hardware)
            hideGenericByKey.getOrPut(key) { ArrayList(1) }.add(rule)
        } else {
            for (d in inc) hideSpecific.getOrPut(d) { ArrayList(2) }.add(rule)
        }
        cosmeticRuleCount++
    }

    private fun addScriptlet(domains: String, inner: String, exception: Boolean) {
        val args = splitArgs(inner)
        val (inc, exc) = splitDomains(domains)
        if (exception) {
            val key = if (args.isEmpty()) "*" else scriptletKey(args)
            if (inc.isEmpty()) scriptletExceptions.getOrPut("") { HashSet() }.add(key)
            else for (d in inc) scriptletExceptions.getOrPut(d) { HashSet() }.add(key)
            return
        }
        if (args.isEmpty() || args[0].isBlank()) return
        val rule = ScriptletRule(args[0].trim().removeSuffix(".js"), args.drop(1), scriptletKey(args), exc)
        if (inc.isEmpty()) scriptletRules.getOrPut("") { ArrayList(1) }.add(rule)
        else for (d in inc) scriptletRules.getOrPut(d) { ArrayList(2) }.add(rule)
        scriptletRuleCount++
    }

    private fun addNetwork(line0: String) {
        var line = line0
        var exception = false
        if (line.startsWith("@@")) {
            exception = true
            line = line.substring(2)
        }
        var pattern = line
        var opts: String? = null
        val dollar = line.lastIndexOf('$')
        if (dollar >= 0 && dollar < line.length - 1) {
            val cand = line.substring(dollar + 1)
            if (OPTIONS_RE.matches(cand)) {
                opts = cand
                pattern = line.substring(0, dollar)
            }
        }

        var typeMask = 0
        var negTypes = 0
        var party = PARTY_ANY
        var domains: DomainConstraint? = null
        var important = false
        var matchCase = false
        var redirect: String? = null
        var pageFlags = 0

        if (opts != null) for (raw in opts.split(',')) {
            val o = raw.trim()
            if (o.isEmpty()) continue
            val neg = o.startsWith("~")
            val name = if (neg) o.substring(1) else o
            val eq = name.indexOf('=')
            val key = if (eq >= 0) name.substring(0, eq) else name
            val value = if (eq >= 0) name.substring(eq + 1) else ""
            val t = TYPE_OPTIONS[key]
            if (t != null) {
                if (neg) negTypes = negTypes or t else typeMask = typeMask or t
                continue
            }
            when (key) {
                "third-party", "3p" -> party = if (neg) PARTY_FIRST else PARTY_THIRD
                "first-party", "1p", "strict1p" -> party = if (neg) PARTY_THIRD else PARTY_FIRST
                "strict3p" -> party = PARTY_THIRD
                "domain", "from" -> domains = DomainConstraint.parse(value) ?: return
                "important" -> important = true
                "match-case" -> matchCase = true
                "redirect" -> redirect = value.substringBefore(':')
                "empty" -> redirect = "nooptext"
                "mp4" -> {
                    redirect = "noopmp4-1s"
                    typeMask = typeMask or ResType.MEDIA
                }
                "all" -> typeMask = typeMask or ResType.DEFAULT
                "document", "doc" -> if (exception) pageFlags = pageFlags or PageFlag.ALLOW_ALL else return
                "elemhide", "ehide" -> if (exception) pageFlags = pageFlags or PageFlag.ELEMHIDE else return
                "generichide", "ghide" -> if (exception) pageFlags = pageFlags or PageFlag.GENERICHIDE else return
                "specifichide", "shide" -> if (exception) pageFlags = pageFlags or PageFlag.SPECIFICHIDE else return
                else -> return // popup, csp, removeparam, redirect-rule, header... unsupported: skip the rule
            }
        }

        if (pageFlags != 0) {
            val rule = makeRule(pattern, ResType.DOCUMENT, PARTY_ANY, domains, false, matchCase, null) ?: return
            pageExceptions.add(PageException(rule, pageFlags))
            networkRuleCount++
            return
        }

        var mask = if (typeMask != 0) typeMask else ResType.DEFAULT
        if (negTypes != 0) mask = mask and negTypes.inv()
        if (mask == 0) return
        val rule = makeRule(pattern, mask, party, domains, important, matchCase, redirect) ?: return
        if (rule.kind == KIND_ALL && domains == null && typeMask == 0 && party == PARTY_ANY) return
        index(rule, exception)
        networkRuleCount++
    }

    private fun makeRule(
        pattern0: String, mask: Int, party: Int, domains: DomainConstraint?,
        important: Boolean, matchCase: Boolean, redirect: String?,
    ): NetworkRule? {
        var p = pattern0.trim()
        if (p.length > 2 && p.startsWith("/") && p.endsWith("/")) {
            return NetworkRule(p.substring(1, p.length - 1), KIND_REGEX, false, false, false, matchCase, mask, party, domains, important, redirect)
        }
        var hostAnchor = false
        var startAnchor = false
        var endAnchor = false
        if (p.startsWith("||")) {
            hostAnchor = true
            p = p.substring(2)
        } else if (p.startsWith("|")) {
            startAnchor = true
            p = p.substring(1)
        }
        if (p.endsWith("|")) {
            endAnchor = true
            p = p.substring(0, p.length - 1)
        }
        while (p.startsWith("*")) {
            p = p.substring(1)
            hostAnchor = false
            startAnchor = false
        }
        while (p.endsWith("*")) {
            p = p.substring(0, p.length - 1)
            endAnchor = false
        }
        if (!matchCase) p = p.lowercase()
        val kind = when {
            p.isEmpty() || p == "^" -> KIND_ALL
            hostAnchor && !endAnchor && HOST_ONLY_RE.matches(p) -> KIND_HOST
            !hostAnchor && !startAnchor && !endAnchor && p.none { it == '*' || it == '^' } -> KIND_PLAIN
            else -> KIND_GLOB
        }
        val pat = if (kind == KIND_HOST) p.removeSuffix("^") else p
        return NetworkRule(pat, kind, hostAnchor, startAnchor, endAnchor, matchCase, mask, party, domains, important, redirect)
    }

    private fun index(rule: NetworkRule, exception: Boolean) {
        val hostMap = if (exception) allowHost else blockHost
        val tokenMap = if (exception) allowToken else blockToken
        val generic = if (exception) allowGeneric else blockGeneric
        when (rule.kind) {
            KIND_HOST -> hostMap.getOrPut(rule.pattern) { ArrayList(1) }.add(rule)
            KIND_PLAIN, KIND_GLOB -> {
                val tok = bestToken(rule.pattern, rule.hostAnchor, rule.startAnchor, rule.endAnchor)
                if (tok != null) tokenMap.getOrPut(tok) { ArrayList(1) }.add(rule) else generic.add(rule)
            }
            else -> generic.add(rule)
        }
    }

    companion object {
        val EMPTY: FilterEngine by lazy { FilterEngine() }

        const val KIND_HOST = 0
        const val KIND_PLAIN = 1
        const val KIND_GLOB = 2
        const val KIND_REGEX = 3
        const val KIND_ALL = 4

        const val PARTY_ANY = 0
        const val PARTY_THIRD = 1
        const val PARTY_FIRST = 2

        private const val MAX_LINE = 4096

        private val HOSTS_RE = Regex("^(?:0\\.0\\.0\\.0|127\\.0\\.0\\.1)\\s+([A-Za-z0-9._-]+)")
        private val HOST_ONLY_RE = Regex("^[a-z0-9._-]+\\^?$")
        private val OPTIONS_RE = Regex("^[\\w~,=|.*:-]+$")
        private val GENERIC_KEY_RE = Regex("^([.#][A-Za-z0-9_-]+)")
        private val COSMETIC_SEPARATORS = listOf("#@?#", "#@$?#", "#@$#", "#@%#", "#$?#", "#?#", "#$#", "#%#", "#@#", "##")
        private val PROCEDURAL = listOf(
            ":has-text(", ":-abp-", ":upward(", ":xpath(", ":matches-css", ":min-text-length(",
            ":watch-attr(", ":matches-path(", ":matches-attr(", ":matches-prop(", ":others(",
            ":shadow(", ":if(", ":if-not(", ":nth-ancestor(", ":remove-attr(", ":remove-class(",
            ":matches-media(", ":contains(",
        )
        private val COMMON_TOKENS = setOf("http", "https", "www", "com", "js", "html", "net", "org")

        private val TYPE_OPTIONS = mapOf(
            "script" to ResType.SCRIPT,
            "image" to ResType.IMAGE,
            "stylesheet" to ResType.STYLESHEET,
            "css" to ResType.STYLESHEET,
            "xmlhttprequest" to ResType.XHR,
            "xhr" to ResType.XHR,
            "media" to ResType.MEDIA,
            "subdocument" to ResType.SUBDOC,
            "frame" to ResType.SUBDOC,
            "font" to ResType.FONT,
            "ping" to ResType.PING,
            "beacon" to ResType.PING,
            "websocket" to ResType.WEBSOCKET,
            "other" to ResType.OTHER,
            "object" to ResType.OTHER,
            "object-subrequest" to ResType.OTHER,
        )

        // Environment for uBO's !#if directives: we behave like desktop Chromium uBO.
        private val ENV = mapOf(
            "env_chromium" to true, "ext_ublock" to true, "cap_html_filtering" to false,
            "cap_user_stylesheet" to false, "env_mobile" to false, "env_firefox" to false,
            "env_safari" to false, "env_edge" to false, "env_legacy" to false, "env_mv3" to false,
            "adguard" to false, "ext_abp" to false, "cap_ipaddress" to false, "true" to true,
        )

        fun build(lists: List<String>): FilterEngine {
            val lines = ArrayList<String>(160_000)
            for (text in lists) preprocess(text, lines)
            val bad = HashSet<String>()
            for (l in lines) {
                if (l.contains("badfilter") && findCosmeticSeparator(l) == null) {
                    removeBadfilter(l)?.let { bad.add(it) }
                }
            }
            val e = FilterEngine()
            for (l in lines) {
                if (bad.isNotEmpty() && l in bad) continue
                if (l.contains("badfilter")) continue
                try {
                    e.addLine(l)
                } catch (_: Exception) {
                }
            }
            return e
        }

        private class Frame(val parentActive: Boolean, val cond: Boolean)

        private fun preprocess(text: String, out: MutableList<String>) {
            val stack = ArrayList<Frame>()
            var active = true
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty()) continue
                if (line.startsWith("!#if ")) {
                    val cond = evalCondition(line.substring(5))
                    stack.add(Frame(active, cond))
                    active = active && cond
                    continue
                }
                if (line.startsWith("!#else")) {
                    val top = stack.lastOrNull() ?: continue
                    active = top.parentActive && !top.cond
                    continue
                }
                if (line.startsWith("!#endif")) {
                    val top = stack.removeLastOrNull() ?: continue
                    active = top.parentActive
                    continue
                }
                if (!active) continue
                if (line[0] == '!' || line[0] == '[' || line.length > MAX_LINE) continue
                out.add(line)
            }
        }

        private fun removeBadfilter(line: String): String? {
            val d = line.lastIndexOf('$')
            if (d < 0) return null
            val opts = line.substring(d + 1).split(',').filter { it.trim() != "badfilter" }
            return if (opts.isEmpty()) line.substring(0, d) else line.substring(0, d) + "$" + opts.joinToString(",")
        }

        private fun evalCondition(expr: String): Boolean = try {
            CondParser(expr.trim()).parseOr()
        } catch (_: Exception) {
            false
        }

        private class CondParser(val s: String) {
            var i = 0
            fun ws() {
                while (i < s.length && s[i] == ' ') i++
            }

            fun parseOr(): Boolean {
                var v = parseAnd()
                while (true) {
                    ws()
                    if (s.startsWith("||", i)) {
                        i += 2
                        val r = parseAnd()
                        v = v || r
                    } else return v
                }
            }

            fun parseAnd(): Boolean {
                var v = parseUnary()
                while (true) {
                    ws()
                    if (s.startsWith("&&", i)) {
                        i += 2
                        val r = parseUnary()
                        v = v && r
                    } else return v
                }
            }

            fun parseUnary(): Boolean {
                ws()
                if (i < s.length && s[i] == '!') {
                    i++
                    return !parseUnary()
                }
                if (i < s.length && s[i] == '(') {
                    i++
                    val v = parseOr()
                    ws()
                    if (i < s.length && s[i] == ')') i++
                    return v
                }
                val st = i
                while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '_')) i++
                if (st == i) throw IllegalStateException("bad expression")
                return ENV[s.substring(st, i)] ?: false
            }
        }

        private fun findCosmeticSeparator(line: String): Pair<Int, String>? {
            var i = line.indexOf('#')
            while (i >= 0) {
                for (sep in COSMETIC_SEPARATORS) if (line.startsWith(sep, i)) return i to sep
                i = line.indexOf('#', i + 1)
            }
            return null
        }

        private fun isDomainList(s: String) =
            s.all { it.isLetterOrDigit() || it == '.' || it == ',' || it == '~' || it == '*' || it == '-' || it == '_' }

        private fun splitDomains(s: String): Pair<List<String>, Array<String>?> {
            if (s.isEmpty()) return emptyList<String>() to null
            val inc = ArrayList<String>()
            val exc = ArrayList<String>()
            for (raw in s.split(',')) {
                val d = raw.trim().lowercase()
                if (d.isEmpty()) continue
                if (d.startsWith("~")) exc.add(d.substring(1)) else inc.add(d)
            }
            return inc to (if (exc.isEmpty()) null else exc.toTypedArray())
        }

        private fun genericKey(selector: String): String? {
            if (selector.contains(',')) return null
            val m = GENERIC_KEY_RE.find(selector) ?: return null
            return m.groupValues[1]
        }

        private fun scriptletKey(args: List<String>): String {
            val name = args[0].trim().removeSuffix(".js")
            return (listOf(name) + args.drop(1).map { it.trim() }).joinToString("\u0000")
        }

        /** Splits uBO scriptlet arguments: comma separated, `\,` escapes, optional quotes. */
        fun splitArgs(s: String): List<String> {
            val out = ArrayList<String>()
            if (s.isBlank()) return out
            var i = 0
            val n = s.length
            while (true) {
                while (i < n && s[i] == ' ') i++
                val sb = StringBuilder()
                if (i < n && (s[i] == '\'' || s[i] == '"' || s[i] == '`')) {
                    val q = s[i]
                    var j = i + 1
                    var closed = false
                    while (j < n) {
                        val c = s[j]
                        if (c == '\\' && j + 1 < n && s[j + 1] == q) {
                            sb.append(q)
                            j += 2
                            continue
                        }
                        if (c == q) {
                            closed = true
                            j++
                            break
                        }
                        sb.append(c)
                        j++
                    }
                    if (closed) {
                        while (j < n && s[j] == ' ') j++
                        if (j >= n || s[j] == ',') {
                            out.add(sb.toString())
                            if (j >= n) break
                            i = j + 1
                            continue
                        }
                    }
                    sb.setLength(0)
                }
                var j = i
                while (j < n) {
                    val c = s[j]
                    if (c == '\\' && j + 1 < n && s[j + 1] == ',') {
                        sb.append(',')
                        j += 2
                        continue
                    }
                    if (c == ',') break
                    sb.append(c)
                    j++
                }
                out.add(sb.toString().trim())
                if (j >= n) break
                i = j + 1
            }
            return out
        }

        private fun isTokenChar(c: Char) = (c in 'a'..'z') || (c in '0'..'9') || c == '%' || (c in 'A'..'Z')

        internal fun tokenize(s: String): List<String> {
            val out = ArrayList<String>(24)
            var start = -1
            for (i in 0..s.length) {
                val tok = i < s.length && isTokenChar(s[i])
                if (tok) {
                    if (start < 0) start = i
                } else if (start >= 0) {
                    if (i - start >= 2) out.add(s.substring(start, i))
                    start = -1
                }
            }
            return out
        }

        private fun bestToken(p: String, hostAnchor: Boolean, startAnchor: Boolean, endAnchor: Boolean): String? {
            var best: String? = null
            var bestScore = -1
            var i = 0
            val n = p.length
            while (i < n) {
                if (!isTokenChar(p[i])) {
                    i++
                    continue
                }
                val s = i
                while (i < n && isTokenChar(p[i])) i++
                val e = i
                if (e - s < 2) continue
                val leftOk = if (s == 0) hostAnchor || startAnchor else p[s - 1] != '*'
                val rightOk = if (e == n) endAnchor else p[e] != '*'
                if (!leftOk || !rightOk) continue
                val tok = p.substring(s, e).lowercase()
                val score = if (tok in COMMON_TOKENS) 0 else tok.length
                if (score > bestScore) {
                    best = tok
                    bestScore = score
                }
            }
            return best
        }
    }
}

object ResType {
    const val SCRIPT = 1
    const val IMAGE = 1 shl 1
    const val STYLESHEET = 1 shl 2
    const val XHR = 1 shl 3
    const val MEDIA = 1 shl 4
    const val SUBDOC = 1 shl 5
    const val FONT = 1 shl 6
    const val PING = 1 shl 7
    const val WEBSOCKET = 1 shl 8
    const val OTHER = 1 shl 9
    const val DOCUMENT = 1 shl 10
    const val DEFAULT = SCRIPT or IMAGE or STYLESHEET or XHR or MEDIA or SUBDOC or FONT or PING or WEBSOCKET or OTHER

    /** WebView doesn't tell us the resource type; requests we can't classify may be any of these. */
    const val UNKNOWN = SCRIPT or XHR or MEDIA or FONT or PING or OTHER
}

object PageFlag {
    const val ALLOW_ALL = 1
    const val ELEMHIDE = 2
    const val GENERICHIDE = 4
    const val SPECIFICHIDE = 8
}

class RequestContext(
    val url: String,
    val urlLower: String,
    val requestHost: String,
    val pageHost: String,
    val type: Int,
    val thirdParty: Boolean,
) {
    val tokens: List<String> by lazy(LazyThreadSafetyMode.NONE) { FilterEngine.tokenize(urlLower) }
}

class BlockResult(val redirect: String?)

class CosmeticRule(val selector: String, val style: String?, val exclude: Array<String>?)

class ScriptletRule(val name: String, val args: List<String>, val key: String, val exclude: Array<String>?)

class CosmeticResult(val css: String, val scriptlets: List<ScriptletRule>, val genericAllowed: Boolean)

class PageException(val rule: NetworkRule, val flags: Int)

class NetworkRule(
    val pattern: String,
    val kind: Int,
    val hostAnchor: Boolean,
    val startAnchor: Boolean,
    val endAnchor: Boolean,
    private val matchCase: Boolean,
    private val typeMask: Int,
    private val party: Int,
    private val domains: DomainConstraint?,
    val important: Boolean,
    val redirect: String?,
) {
    @Volatile
    private var regex: Regex? = null

    @Volatile
    private var broken = false

    fun matches(ctx: RequestContext): Boolean {
        if (typeMask and ctx.type == 0) return false
        if (party == FilterEngine.PARTY_THIRD && !ctx.thirdParty) return false
        if (party == FilterEngine.PARTY_FIRST && ctx.thirdParty) return false
        if (domains != null && !domains.matches(ctx.pageHost)) return false
        return when (kind) {
            FilterEngine.KIND_ALL -> true
            FilterEngine.KIND_HOST -> {
                val h = ctx.requestHost
                h == pattern || (h.length > pattern.length && h.endsWith(pattern) && h[h.length - pattern.length - 1] == '.')
            }
            FilterEngine.KIND_PLAIN -> (if (matchCase) ctx.url else ctx.urlLower).contains(pattern)
            FilterEngine.KIND_REGEX -> compiled()?.containsMatchIn(ctx.url) ?: false
            else -> compiled()?.containsMatchIn(if (matchCase) ctx.url else ctx.urlLower) ?: false
        }
    }

    private fun compiled(): Regex? {
        regex?.let { return it }
        if (broken) return null
        return try {
            val r = if (kind == FilterEngine.KIND_REGEX) {
                if (matchCase) Regex(pattern) else Regex(pattern, RegexOption.IGNORE_CASE)
            } else {
                Regex(globToRegex())
            }
            regex = r
            r
        } catch (_: Exception) {
            broken = true
            null
        }
    }

    private fun globToRegex(): String {
        val sb = StringBuilder(pattern.length + 32)
        if (hostAnchor) sb.append("^[a-z][a-z0-9+.-]*:/+(?:[^/?#]*\\.)?")
        else if (startAnchor) sb.append('^')
        for (c in pattern) {
            when {
                c == '*' -> sb.append(".*")
                c == '^' -> sb.append("(?:[^\\w.%-]|$)")
                c.isLetterOrDigit() -> sb.append(c)
                else -> sb.append('\\').append(c)
            }
        }
        if (endAnchor) sb.append('$')
        return sb.toString()
    }
}
