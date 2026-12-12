// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.filterlist

/**
 * IPv4 blocklists ("1.2.3.0/24", "1.2.3.4", with # or ; comments). Ranges are merged and kept
 * as sorted start/end pairs. Private, local and other reserved networks are never blocked,
 * so a list can't cut the phone off from the home network.
 */
object IpRules {

    // start/end of reserved IPv4 networks
    private val RESERVED: List<LongRange> =
        listOf("0.0.0.0/8", "10.0.0.0/8", "100.64.0.0/10", "127.0.0.0/8", "169.254.0.0/16", "172.16.0.0/12",
            "192.0.0.0/24", "192.168.0.0/16", "198.18.0.0/15", "224.0.0.0/3")
            .map { parseCidr(it)!! }

    class Matcher(private val starts: LongArray, private val ends: LongArray) {
        val rangeCount: Int get() = starts.size

        fun isBlocked(ip: String): Boolean {
            if (starts.isEmpty()) return false
            val v = parseIp(ip.trim().removePrefix("::ffff:")) ?: return false
            // last range starting at or before v
            var lo = 0
            var hi = starts.size - 1
            var found = -1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (starts[mid] <= v) {
                    found = mid
                    lo = mid + 1
                } else {
                    hi = mid - 1
                }
            }
            return found >= 0 && v <= ends[found]
        }

        companion object {
            val EMPTY = Matcher(LongArray(0), LongArray(0))
        }
    }

    class Builder {
        private val ranges = ArrayList<LongRange>()

        fun add(r: LongRange) {
            ranges.add(r)
        }

        fun build(): Matcher {
            if (ranges.isEmpty()) return Matcher.EMPTY
            ranges.sortBy { it.first }
            val starts = ArrayList<Long>()
            val ends = ArrayList<Long>()
            for (r in ranges) {
                if (starts.isNotEmpty() && r.first <= ends.last() + 1) {
                    if (r.last > ends.last()) ends[ends.size - 1] = r.last
                } else {
                    starts.add(r.first)
                    ends.add(r.last)
                }
            }
            return Matcher(starts.toLongArray(), ends.toLongArray())
        }
    }

    /** The range on this line, or null for comments, IPv6 and reserved networks. */
    fun parseLine(raw: String): LongRange? {
        val token = raw.substringBefore('#').substringBefore(';').trim().split(' ', '\t').firstOrNull().orEmpty()
        if (token.isEmpty()) return null
        val r = parseCidr(token) ?: return null
        // a list entry wider than /8 is a mistake, not a network to block
        if (r.last - r.first + 1 > (1L shl 24)) return null
        if (RESERVED.any { it.first <= r.last && r.first <= it.last }) return null
        return r
    }

    internal fun parseCidr(s: String): LongRange? {
        val slash = s.indexOf('/')
        val ip = parseIp(if (slash < 0) s else s.substring(0, slash)) ?: return null
        val bits = if (slash < 0) 32 else s.substring(slash + 1).toIntOrNull() ?: return null
        if (bits !in 0..32) return null
        val size = 1L shl (32 - bits)
        val start = ip and (size - 1).inv() and 0xFFFFFFFFL
        return start..(start + size - 1)
    }

    internal fun parseIp(s: String): Long? {
        val parts = s.split('.')
        if (parts.size != 4) return null
        var v = 0L
        for (p in parts) {
            val n = p.toIntOrNull() ?: return null
            if (n !in 0..255 || p.isEmpty() || p.length > 3) return null
            v = (v shl 8) or n.toLong()
        }
        return v
    }
}
