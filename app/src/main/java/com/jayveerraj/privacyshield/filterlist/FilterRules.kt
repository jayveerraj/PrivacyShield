// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.filterlist

/**
 * Parses filter list lines and matches domains against them.
 *
 * Supported formats: hosts files ("0.0.0.0 ads.example.com"), plain domains, wildcard domains
 * ("*.example.com") and the domain rules of ad-blocker syntax ("||example.com^", exceptions
 * "@@||example.com^"). Rules that need a page or URL path (cosmetic or path rules) can't be
 * applied to DNS and are skipped.
 *
 * Every rule blocks the domain and all of its subdomains. An exception rule wins over a block
 * rule. Domains are stored as sorted 64-bit hashes, about 8 bytes per domain.
 */
object FilterRules {

    // ad-blocker rule options that still mean "block the whole domain"
    private val DOMAIN_WIDE_OPTIONS =
        setOf("important", "all", "third-party", "3p", "document", "doc", "popup", "first-party", "1p")

    private val HOSTS_IPS = setOf("0.0.0.0", "127.0.0.1", "::", "::0", "::1", "0", "255.255.255.255")
    private val LOCAL_NAMES = setOf("localhost.localdomain", "local.localdomain")

    class Matcher(private val blocked: LongArray, private val allowed: LongArray) {
        val blockedCount: Int get() = blocked.size

        // true when an allow rule covers the domain or one of its parent domains
        fun isAllowed(fqdn: String): Boolean {
            if (allowed.isEmpty()) return false
            val d = normalize(fqdn) ?: return false
            var start = 0
            while (true) {
                val dot = d.indexOf('.', start)
                if (dot < 0) return false
                if (allowed.binarySearch(hash(d, start)) >= 0) return true
                start = dot + 1
            }
        }

        // checks the domain and each parent domain, but never the bare top-level domain
        fun isBlocked(fqdn: String): Boolean {
            if (blocked.isEmpty()) return false
            val d = normalize(fqdn) ?: return false
            var hit = false
            var start = 0
            while (true) {
                val dot = d.indexOf('.', start)
                if (dot < 0) break
                val h = hash(d, start)
                if (allowed.isNotEmpty() && allowed.binarySearch(h) >= 0) return false
                if (!hit && blocked.binarySearch(h) >= 0) hit = true
                start = dot + 1
            }
            return hit
        }

        companion object {
            val EMPTY = Matcher(LongArray(0), LongArray(0))
        }
    }

    /** Collects hashes from many lists and builds one [Matcher]. */
    class Builder {
        private var blocked = LongArray(1024)
        private var blockedSize = 0
        private var allowed = LongArray(64)
        private var allowedSize = 0

        fun addBlocked(domain: String) {
            if (blockedSize == blocked.size) blocked = blocked.copyOf(blocked.size * 2)
            blocked[blockedSize++] = hash(domain, 0)
        }

        fun addAllowed(domain: String) {
            if (allowedSize == allowed.size) allowed = allowed.copyOf(allowed.size * 2)
            allowed[allowedSize++] = hash(domain, 0)
        }

        fun build(): Matcher = Matcher(sortedUnique(blocked, blockedSize), sortedUnique(allowed, allowedSize))

        private fun sortedUnique(a: LongArray, size: Int): LongArray {
            if (size == 0) return LongArray(0)
            val s = a.copyOf(size)
            s.sort()
            var n = 1
            for (i in 1 until s.size) {
                if (s[i] != s[n - 1]) s[n++] = s[i]
            }
            return s.copyOf(n)
        }
    }

    /**
     * Parses one line, calling [onBlock] or [onAllow] for each domain it contains.
     * Returns the number of domains found.
     */
    fun parseLine(raw: String, onBlock: (String) -> Unit, onAllow: (String) -> Unit): Int {
        var line = raw.trim()
        if (line.isEmpty()) return 0
        val first = line[0]
        if (first == '#' || first == '!' || first == '[') return 0

        if (line.startsWith("@@")) {
            val d = parseAdblockDomain(line.substring(2)) ?: return 0
            onAllow(d)
            return 1
        }
        if (line.startsWith("||")) {
            val d = parseAdblockDomain(line) ?: return 0
            onBlock(d)
            return 1
        }

        // inline comments in hosts files follow whitespace; "example.com##.ad" is a page rule
        val comment = line.indexOfFirst { it == ' ' || it == '\t' }.let { ws ->
            if (ws < 0) -1 else line.indexOf('#', ws)
        }
        if (comment >= 0) line = line.substring(0, comment).trim()
        if (line.isEmpty()) return 0

        val parts = line.split(' ', '\t').filter { it.isNotEmpty() }
        if (parts.size == 1) {
            val d = normalize(parts[0].removePrefix("*.").removePrefix(".")) ?: return 0
            onBlock(d)
            return 1
        }
        // hosts format: an address followed by one or more host names
        if (parts[0] !in HOSTS_IPS) return 0
        var n = 0
        for (i in 1 until parts.size) {
            val d = normalize(parts[i]) ?: continue
            onBlock(d)
            n++
        }
        return n
    }

    // "||example.com^" or "||example.com^$important"; null for anything that isn't domain-wide
    private fun parseAdblockDomain(rule: String): String? {
        if (!rule.startsWith("||")) return null
        val caret = rule.indexOf('^')
        if (caret < 0) return null
        val rest = rule.substring(caret + 1).removePrefix("|")
        if (rest.isNotEmpty()) {
            if (!rest.startsWith("$")) return null
            val options = rest.substring(1).split(',')
            if (options.any { it.trim().lowercase() !in DOMAIN_WIDE_OPTIONS }) return null
        }
        return normalize(rule.substring(2, caret))
    }

    /** Lowercases and validates a domain; returns null if it isn't a usable domain name. */
    fun normalize(input: String): String? {
        val d = input.trim().trimEnd('.').lowercase()
        if (d.length < 3 || d.length > 253) return null
        if (d[0] == '.' || d[0] == '-') return null
        var dots = 0
        var prev = '.'
        for (c in d) {
            val ok = (c in 'a'..'z') || (c in '0'..'9') || c == '-' || c == '_' || c == '.'
            if (!ok) return null
            if (c == '.') {
                if (prev == '.') return null
                dots++
            }
            prev = c
        }
        if (dots == 0) return null
        // reject IP addresses: the last label is all digits
        val lastLabel = d.substring(d.lastIndexOf('.') + 1)
        if (lastLabel.all { it in '0'..'9' }) return null
        if (d in LOCAL_NAMES) return null
        return d
    }

    // FNV-1a 64-bit hash of s[start..]
    internal fun hash(s: String, start: Int): Long {
        var h = -0x340d631b7bdddcdbL
        for (i in start until s.length) {
            h = h xor s[i].code.toLong()
            h *= 0x100000001b3L
        }
        return h
    }
}
