/*
 * Copyright (c) 2026, AoceanP <https://github.com/AoceanP>
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * 1. Redistributions of source code must retain the above copyright notice, this
 *    list of conditions and the following disclaimer.
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND
 * ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED
 * WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
 * DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR CONTRIBUTORS BE LIABLE FOR
 * ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES
 * (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
 * LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND
 * ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
 * (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package com.grindset;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * Everything tracked for each method: XP (in its main skill and any others it trains), what it
 * made and what it used up, actions, time spent, and games for minigames. Rates are per hour
 * of activity with breaks over 5 minutes left out; the trip rate counts banking and walking too.
 *
 * Thread-safe: the client thread records, the panel reads snapshots.
 */
final class MethodStats
{
	/** A session needs this much activity before it can be a method's best. */
	static final long BEST_MIN_MILLIS = 10 * 60_000L;
	/** Each method keeps its latest trips and sessions, newest first. */
	static final int TRIPS_KEPT = 10;
	static final int SESSIONS_KEPT = 10;
	/** A session needs this much activity to go in the history. */
	static final long SESSION_MIN_MILLIS = 5 * 60_000L;
	/** Dropping at least this share of what's gathered means the method is power-training. */
	static final double DROPPING_SHARE = 0.8;

	static final class Line
	{
		final int itemId;
		final String name;
		long quantity;
		long unitPrice;
		long haPrice;
		final boolean reward;

		Line(int itemId, String name, long quantity, long unitPrice, long haPrice, boolean reward)
		{
			this.itemId = itemId;
			this.name = name;
			this.quantity = quantity;
			this.unitPrice = unitPrice;
			this.haPrice = haPrice;
			this.reward = reward;
		}

		long price(boolean highAlchemy)
		{
			return highAlchemy ? haPrice : unitPrice;
		}
	}

	/**
	 * One trip: from leaving the bank (or starting the method) to banking again, switching method or
	 * logging out. Plain data, saved as is.
	 */
	static final class Trip
	{
		long endMillis;
		long millis;
		long xp;
		// Profit at Grand Exchange and at High Alchemy prices: made minus used.
		long gpValue;
		long haValue;

		long value(boolean highAlchemy)
		{
			return highAlchemy ? haValue : gpValue;
		}
	}

	/**
	 * One login session's play at a method. Plain data, saved as is.
	 */
	static final class Session
	{
		long endMillis;
		long activeMillis;
		long xp;

		double xpPerHour()
		{
			return ActivityTimer.perHour(xp, activeMillis);
		}
	}

	private static final class Entry
	{
		final String name;
		String skill;
		// Where it was last done: "Piscatorial", or null for a spot that isn't known.
		String area;
		final Map<String, Long> xp = new LinkedHashMap<>();
		final Map<Integer, Line> made = new LinkedHashMap<>();
		final Map<Integer, Line> used = new LinkedHashMap<>();
		final Map<Integer, Long> dropped = new HashMap<>();
		long actions;
		final ActivityTimer activity = new ActivityTimer();
		final TripTimer trip = new TripTimer();
		int games;
		double bestXpPerHour;
		// This session (since logging in): not saved.
		long sessionXp;
		final ActivityTimer session = new ActivityTimer();
		// The trip going on now, and the latest trips and sessions, newest first.
		long tripStart = -1;
		long tripXp;
		// What the trip going on now used up, and what the last whole trip did, for Trips left.
		final Map<Integer, Long> tripUsed = new HashMap<>();
		Map<Integer, Long> lastTripUsed = new HashMap<>();
		int tripsLeft = -1;
		String tripsLeftItem;
		long tripGp;
		long tripHa;
		final List<Trip> trips = new ArrayList<>();
		final List<Session> sessions = new ArrayList<>();
		// Methods combined into this one: what they do from now on counts here too.
		final Set<String> includes = new LinkedHashSet<>();

		Entry(String name, String skill)
		{
			this.name = name;
			this.skill = skill;
		}

		long mainXp()
		{
			return xp.getOrDefault(skill, 0L);
		}
	}

	/**
	 * Plain data for saving with Gson.
	 */
	static final class Saved
	{
		String name;
		String skill;
		String area;
		Map<String, Long> xp;
		List<SavedLine> made;
		List<SavedLine> used;
		Map<Integer, Long> dropped;
		long actions;
		long activeMillis;
		long lastMillis = -1;
		long tripMillis;
		long fightMillis;
		int games;
		double bestXpPerHour;
		List<Trip> trips;
		List<Session> sessions;
		/** Methods combined into this one; missing in saves from before 1.4.0. */
		List<String> includes;
	}

	static final class SavedLine
	{
		int id;
		String name;
		long quantity;
		long unitPrice;
		long haPrice;
		boolean reward;
	}

	/**
	 * A read-only view of one method for the panel and overlay.
	 */
	static final class Snapshot
	{
		final String name;
		final String skill;
		final String area;
		final long xp;
		final double xpPerHour;
		/** Other skills this method trains, with their XP/hr. */
		final Map<String, Double> otherXpPerHour = new LinkedHashMap<>();
		final double gpPerHour;
		final double spotGpPerHour;
		final double madePerHour;
		final double usedPerHour;
		final double actionsPerHour;
		final double gamesPerHour;
		final int games;
		final long made;
		final long used;
		final long value;
		final boolean dropping;
		final boolean now;
		final boolean away;
		final double bestXpPerHour;
		final long lastMillis;
		/** The item that best shows the method, for its icon: what it makes most of, or uses most. */
		final int iconItemId;
		/** The latest trips and sessions, newest first. */
		final List<Trip> trips;
		final List<Session> sessions;
		/** Whole trips your bank and pack cover, as of closing the bank; -1 when not known. */
		final int tripsLeft;
		final String tripsLeftItem;
		/** Methods combined into this one, in the order they were added. */
		final List<String> includes;

		Snapshot(Entry e, boolean highAlchemy, boolean countDropped, boolean current, long nowMillis)
		{
			name = e.name;
			skill = e.skill;
			area = e.area;
			xp = e.mainXp();
			long active = e.activity.getActiveMillis();
			xpPerHour = ActivityTimer.perHour(xp, active);
			e.xp.forEach((s, n) ->
			{
				if (!s.equals(e.skill))
				{
					otherXpPerHour.put(s, ActivityTimer.perHour(n, active));
				}
			});
			long gathered = 0;
			long droppedTotal = 0;
			long v = 0;
			for (Line line : e.made.values())
			{
				long dropped = Math.min(line.quantity, e.dropped.getOrDefault(line.itemId, 0L));
				long kept = countDropped ? line.quantity : line.quantity - dropped;
				v += kept * line.price(highAlchemy);
				if (!line.reward)
				{
					gathered += line.quantity;
					droppedTotal += dropped;
				}
			}
			long usedTotal = 0;
			for (Line line : e.used.values())
			{
				v -= line.quantity * line.price(highAlchemy);
				usedTotal += line.quantity;
			}
			made = gathered;
			used = usedTotal;
			value = v;
			dropping = gathered > 0 && droppedTotal >= gathered * DROPPING_SHARE;
			away = e.trip.isAway(nowMillis, current);
			gpPerHour = ActivityTimer.perHour(v, e.trip.getTripMillis(nowMillis, current));
			spotGpPerHour = ActivityTimer.perHour(v, e.trip.getFightMillis());
			madePerHour = ActivityTimer.perHour(gathered, active);
			usedPerHour = ActivityTimer.perHour(usedTotal, active);
			actionsPerHour = ActivityTimer.perHour(e.actions, active);
			games = e.games;
			gamesPerHour = ActivityTimer.perHour(e.games, active);
			now = current && !away;
			bestXpPerHour = e.bestXpPerHour;
			lastMillis = e.activity.getLastMillis();
			int icon = mostOf(e.made);
			// Only coins made (an alch, a stall): the item used shows it better.
			if ((icon < 0 || isCoins(e.made.get(icon))) && !e.used.isEmpty())
			{
				icon = mostOf(e.used);
			}
			iconItemId = icon;
			trips = new ArrayList<>(e.trips);
			sessions = new ArrayList<>(e.sessions);
			tripsLeft = e.tripsLeft;
			tripsLeftItem = e.tripsLeftItem;
			includes = new ArrayList<>(e.includes);
		}

		private static boolean isCoins(Line line)
		{
			return line != null && "Coins".equalsIgnoreCase(line.name);
		}

		private static int mostOf(Map<Integer, Line> lines)
		{
			Line best = null;
			for (Line line : lines.values())
			{
				// Coins only if there's nothing else.
				boolean coins = isCoins(line);
				if (best == null || (!coins && (isCoins(best) || line.quantity > best.quantity)))
				{
					best = line;
				}
			}
			return best == null ? -1 : best.itemId;
		}
	}

	private final Map<String, Entry> entries = new LinkedHashMap<>();
	/** A combined method's name to the card it counts toward, rebuilt from each entry's includes. */
	private final Map<String, String> combinedInto = new HashMap<>();
	private String current;
	private int revision;
	private LongSupplier clock = System::currentTimeMillis;

	/**
	 * @param skill the skill the XP is in: the method's main skill, or another it also trains
	 */
	synchronized void recordXp(String method, String mainSkill, String skill, long xp, long nowMillis)
	{
		if (xp <= 0)
		{
			return;
		}
		Entry e = entry(method, mainSkill);
		e.xp.merge(skill, xp, Long::sum);
		if (skill.equals(e.skill))
		{
			e.sessionXp += xp;
			e.tripXp += xp;
			e.actions++;
		}
		mark(e, nowMillis);
	}

	/**
	 * Something the method made or gathered (or, as a reward, collected later).
	 */
	synchronized void recordMade(String method, String skill, int itemId, String itemName, long quantity,
		long unitPrice, long haPrice, boolean reward, long nowMillis)
	{
		if (quantity <= 0)
		{
			return;
		}
		Entry e = entry(method, skill);
		add(e.made, itemId, itemName, quantity, unitPrice, haPrice, reward);
		e.tripGp += quantity * unitPrice;
		e.tripHa += quantity * haPrice;
		mark(e, nowMillis);
	}

	/**
	 * Something the method used up: logs burned, bones offered, ingredients, planks.
	 */
	synchronized void recordUsed(String method, String skill, int itemId, String itemName, long quantity,
		long unitPrice, long haPrice, long nowMillis)
	{
		if (quantity <= 0)
		{
			return;
		}
		Entry e = entry(method, skill);
		add(e.used, itemId, itemName, quantity, unitPrice, haPrice, false);
		e.tripUsed.merge(itemId, quantity, Long::sum);
		e.tripGp -= quantity * unitPrice;
		e.tripHa -= quantity * haPrice;
		mark(e, nowMillis);
	}

	private static void add(Map<Integer, Line> lines, int itemId, String itemName, long quantity, long unitPrice,
		long haPrice, boolean reward)
	{
		Line line = lines.get(itemId);
		if (line == null)
		{
			lines.put(itemId, new Line(itemId, itemName, quantity, unitPrice, haPrice, reward));
			return;
		}
		line.quantity += quantity;
		// The latest price, so the value follows the market.
		line.unitPrice = unitPrice;
		line.haPrice = haPrice;
	}

	/**
	 * Where the method is being done, for its card: "Piscatorial".
	 */
	synchronized void setArea(String method, String area)
	{
		Entry e = method == null || area == null ? null : entries.get(resolve(method));
		if (e != null && !area.equals(e.area))
		{
			e.area = area;
			revision++;
		}
	}

	/**
	 * Items of this method dropped on the floor (power-training).
	 */
	synchronized void recordDropped(String method, int itemId, long quantity)
	{
		Entry e = method == null ? null : entries.get(resolve(method));
		if (e == null || quantity <= 0 || !e.made.containsKey(itemId))
		{
			return;
		}
		e.dropped.merge(itemId, quantity, Long::sum);
		revision++;
	}

	synchronized void recordGame(String method, String skill, long nowMillis)
	{
		Entry e = entry(method, skill);
		e.games++;
		mark(e, nowMillis);
	}

	private Entry entry(String method, String skill)
	{
		Entry e = entries.computeIfAbsent(resolve(method), n -> new Entry(n, skill));
		if (e.skill == null)
		{
			e.skill = skill;
		}
		return e;
	}

	private void mark(Entry e, long nowMillis)
	{
		e.activity.mark(nowMillis);
		e.session.mark(nowMillis);
		if (current != null && !current.equals(e.name))
		{
			Entry last = entries.get(current);
			if (last != null)
			{
				last.trip.end();
				closeTrip(last, last.activity.getLastMillis());
			}
		}
		if (e.tripStart < 0)
		{
			e.tripStart = nowMillis;
		}
		current = e.name;
		e.trip.mark(nowMillis);
		revision++;
	}

	/**
	 * WHAT: Ends the current method's trip, as when you open the bank.
	 * WHY: The trip log shows each trip from leaving the bank to banking again.
	 * PRE: nowMillis is the current time.
	 * POST: The trip is in the method's log if it gave XP; the next action starts a new one.
	 * RETURN: Nothing.
	 * THROWS: Nothing.
	 */
	synchronized void endTrip(long nowMillis)
	{
		Entry e = current == null ? null : entries.get(current);
		if (e != null)
		{
			closeTrip(e, nowMillis);
		}
	}

	private void closeTrip(Entry e, long endMillis)
	{
		if (e.tripStart >= 0 && e.tripXp > 0 && endMillis > e.tripStart)
		{
			Trip t = new Trip();
			t.endMillis = endMillis;
			t.millis = endMillis - e.tripStart;
			t.xp = e.tripXp;
			t.gpValue = e.tripGp;
			t.haValue = e.tripHa;
			keep(e.trips, t, TRIPS_KEPT);
			revision++;
			if (!e.tripUsed.isEmpty())
			{
				e.lastTripUsed = new HashMap<>(e.tripUsed);
			}
		}
		e.tripUsed.clear();
		e.tripStart = -1;
		e.tripXp = 0;
		e.tripGp = 0;
		e.tripHa = 0;
	}

	/**
	 * WHAT: Works out how many more trips the current method's supplies cover, from what its last
	 * trip used and what you have in the bank and your pack.
	 * WHY: Closing the bank, you see "14 trips (Yew logs)" and know when to restock.
	 * PRE: have holds item counts from the bank and inventory together.
	 * POST: The current method's trips left is updated; methods that use nothing show none.
	 * RETURN: Nothing.
	 * THROWS: Nothing.
	 */
	synchronized void updateTripsLeft(Map<Integer, Long> have)
	{
		Entry e = current == null ? null : entries.get(current);
		if (e == null)
		{
			return;
		}
		long[] left = tripsLeft(e.lastTripUsed, have);
		e.tripsLeft = left == null ? -1 : (int) Math.min(Integer.MAX_VALUE, left[0]);
		Line line = left == null ? null : e.used.get((int) left[1]);
		e.tripsLeftItem = line == null ? null : line.name;
		revision++;
	}

	/**
	 * WHAT: Whole trips that what you have covers, and which item runs out first.
	 * WHY: Kept apart from the stats so it can be tested.
	 * PRE: perTrip is what one trip used; have is what you hold. Either may be empty.
	 * POST: Nothing changes.
	 * RETURN: {trips, item id that runs out first}, or null when the trip used nothing
	 * THROWS: Nothing.
	 */
	static long[] tripsLeft(Map<Integer, Long> perTrip, Map<Integer, Long> have)
	{
		long[] best = null;
		for (Map.Entry<Integer, Long> e : perTrip.entrySet())
		{
			if (e.getValue() == null || e.getValue() <= 0)
			{
				continue;
			}
			long trips = have.getOrDefault(e.getKey(), 0L) / e.getValue();
			if (best == null || trips < best[0])
			{
				best = new long[]{trips, e.getKey()};
			}
		}
		return best;
	}

	private static <T> void keep(List<T> list, T item, int max)
	{
		list.add(0, item);
		while (list.size() > max)
		{
			list.remove(list.size() - 1);
		}
	}

	/**
	 * @return whether the method has gathered this item, so dropping it counts as power-training
	 */
	synchronized boolean hasMade(String method, int itemId)
	{
		Entry e = method == null ? null : entries.get(resolve(method));
		return e != null && e.made.containsKey(itemId);
	}

	/**
	 * @return the method being done, or null
	 */
	synchronized String getCurrent()
	{
		return current;
	}

	/**
	 * @return the main skill of a method, or null
	 */
	synchronized String skillOf(String method)
	{
		Entry e = method == null ? null : entries.get(resolve(method));
		return e == null ? null : e.skill;
	}

	/**
	 * @return when the method was last done, or -1
	 */
	synchronized long lastMillis(String method)
	{
		Entry e = method == null ? null : entries.get(resolve(method));
		return e == null ? -1 : e.activity.getLastMillis();
	}

	/**
	 * Logged out: the current trip ends and this session's numbers start again next time.
	 */
	synchronized void endSession()
	{
		updateBest();
		Entry last = current == null ? null : entries.get(current);
		if (last != null)
		{
			last.trip.end();
			closeTrip(last, last.activity.getLastMillis());
		}
		current = null;
		long now = clock.getAsLong();
		for (Entry e : entries.values())
		{
			// Sessions long enough to mean something go in the history.
			if (e.session.getActiveMillis() >= SESSION_MIN_MILLIS && e.sessionXp > 0)
			{
				Session done = new Session();
				done.endMillis = now;
				done.activeMillis = e.session.getActiveMillis();
				done.xp = e.sessionXp;
				keep(e.sessions, done, SESSIONS_KEPT);
				revision++;
			}
			e.sessionXp = 0;
			e.session.reset();
		}
	}

	/**
	 * Keeps each method's best session XP/hr. Sessions shorter than 10 minutes don't count.
	 */
	synchronized void updateBest()
	{
		for (Entry e : entries.values())
		{
			if (e.session.getActiveMillis() >= BEST_MIN_MILLIS)
			{
				double rate = ActivityTimer.perHour(e.sessionXp, e.session.getActiveMillis());
				if (rate > e.bestXpPerHour)
				{
					e.bestXpPerHour = rate;
					revision++;
				}
			}
		}
	}

	synchronized List<Snapshot> snapshot(boolean highAlchemy, boolean countDropped)
	{
		long now = clock.getAsLong();
		List<Snapshot> out = new ArrayList<>(entries.size());
		for (Entry e : entries.values())
		{
			out.add(new Snapshot(e, highAlchemy, countDropped, e.name.equals(current), now));
		}
		// What you're doing now first, then most recent.
		out.sort((a, b) -> a.now != b.now ? (a.now ? -1 : 1) : Long.compare(b.lastMillis, a.lastMillis));
		return out;
	}

	/**
	 * WHAT: A snapshot of only the method being done.
	 * WHY: The overlay needs it every tick, and snapshotting every method grew with the list.
	 * PRE: None.
	 * POST: Nothing changes.
	 * RETURN: the method being done, or null if there isn't one
	 * THROWS: Nothing.
	 */
	synchronized Snapshot currentSnapshot(boolean highAlchemy, boolean countDropped)
	{
		Entry e = current == null ? null : entries.get(current);
		return e == null ? null : new Snapshot(e, highAlchemy, countDropped, true, clock.getAsLong());
	}

	synchronized void remove(String method)
	{
		if (entries.remove(method) != null)
		{
			// Whatever was combined into it is tracked on its own again.
			rebuildCombined();
			revision++;
		}
		if (method.equals(current))
		{
			current = null;
		}
	}

	/**
	 * Clears a method's numbers but keeps it on the list.
	 */
	synchronized void reset(String method)
	{
		Entry e = entries.get(method);
		if (e != null)
		{
			Entry fresh = new Entry(method, e.skill);
			// Resetting clears the numbers, not what's combined into it.
			fresh.includes.addAll(e.includes);
			entries.put(method, fresh);
			if (method.equals(current))
			{
				current = null;
			}
			revision++;
		}
	}

	/**
	 * WHAT: The card a method's actions count toward.
	 * FUNCTION: combinedInto holds each combined name and the card it went into; anything else is its own card.
	 * WHY: After "Prayer potion(4)" is combined into "Prayer potion(3)", a lucky 4-dose from an Amulet of chemistry
	 * should add to the 3-dose card instead of making a new one.
	 * PRE: Called with this object's lock held.
	 * POST: Nothing changes.
	 * RETURN: the card's name, which is method itself when it isn't combined (null stays null)
	 * THROWS: Nothing.
	 */
	private String resolve(String method)
	{
		String into = method == null ? null : combinedInto.get(method);
		return into == null ? method : into;
	}

	/**
	 * WHAT: Rebuilds combinedInto from every card's includes.
	 * FUNCTION: It clears the map and adds each included name pointing at its card. A name that's a card of its own
	 * is skipped, so a card always wins over an old combine.
	 * WHY: The includes live on the cards so they're saved with them; the map just makes lookups quick.
	 * PRE: Called with this object's lock held.
	 * POST: combinedInto matches the cards.
	 * RETURN: Nothing.
	 * THROWS: Nothing.
	 */
	private void rebuildCombined()
	{
		combinedInto.clear();
		for (Entry e : entries.values())
		{
			for (String n : e.includes)
			{
				if (!entries.containsKey(n))
				{
					combinedInto.put(n, e.name);
				}
			}
		}
	}

	/**
	 * WHAT: Combines one method into another: their stats add up on one card, and from now on the first counts as
	 * the second.
	 * FUNCTION: If from is being done now, its trip is closed first and into becomes the current method. Then XP,
	 * made, used, dropped, actions, games, active and trip time, this session's numbers and the trip and session logs
	 * are added onto into; the best XP/hr keeps the higher of the two. from and anything already combined into it are
	 * added to into's includes, and from's card goes away.
	 * WHY: The same grind can show up as two methods, like 3-dose and 4-dose potions, and seeing them together tells
	 * you more. Asked for in Grindset issue #1.
	 * PRE: from and into are names of two different cards.
	 * POST: Only into is left, with both sets of numbers; revision moves on so the panel and save notice.
	 * RETURN: true when they were combined, false when either name isn't a card or they're the same
	 * THROWS: Nothing.
	 */
	synchronized boolean combine(String from, String into)
	{
		Entry a = from == null ? null : entries.get(from);
		Entry b = into == null ? null : entries.get(into);
		if (a == null || b == null || a == b)
		{
			return false;
		}
		if (from.equals(current))
		{
			a.trip.end();
			closeTrip(a, a.activity.getLastMillis());
			current = into;
		}
		a.xp.forEach((skill, n) -> b.xp.merge(skill, n, Long::sum));
		addLines(a.made, b.made);
		addLines(a.used, b.used);
		a.dropped.forEach((id, n) -> b.dropped.merge(id, n, Long::sum));
		b.actions += a.actions;
		b.games += a.games;
		b.bestXpPerHour = Math.max(b.bestXpPerHour, a.bestXpPerHour);
		b.activity.restore(b.activity.getActiveMillis() + a.activity.getActiveMillis(),
			Math.max(b.activity.getLastMillis(), a.activity.getLastMillis()));
		b.trip.add(a.trip);
		b.sessionXp += a.sessionXp;
		b.session.restore(b.session.getActiveMillis() + a.session.getActiveMillis(),
			Math.max(b.session.getLastMillis(), a.session.getLastMillis()));
		addNewest(a.trips, b.trips, (x, y) -> Long.compare(y.endMillis, x.endMillis), TRIPS_KEPT);
		addNewest(a.sessions, b.sessions, (x, y) -> Long.compare(y.endMillis, x.endMillis), SESSIONS_KEPT);
		if (b.lastTripUsed.isEmpty())
		{
			b.lastTripUsed = a.lastTripUsed;
		}
		if (b.tripsLeft < 0)
		{
			b.tripsLeft = a.tripsLeft;
			b.tripsLeftItem = a.tripsLeftItem;
		}
		if (b.area == null)
		{
			b.area = a.area;
		}
		b.includes.add(from);
		b.includes.addAll(a.includes);
		b.includes.remove(into);
		entries.remove(from);
		rebuildCombined();
		revision++;
		return true;
	}

	/**
	 * WHAT: Tracks a combined method on its own again.
	 * FUNCTION: It takes name out of into's includes and rebuilds combinedInto.
	 * WHY: If you combined the wrong thing, you can stop it. The stats so far stay on into's card, since there's no
	 * telling which part came from which.
	 * PRE: into is a card; name is one of its includes.
	 * POST: name's next action makes a card of its own.
	 * RETURN: true when name was combined into into
	 * THROWS: Nothing.
	 */
	synchronized boolean separate(String into, String name)
	{
		Entry e = into == null ? null : entries.get(into);
		if (e == null || name == null || !e.includes.remove(name))
		{
			return false;
		}
		rebuildCombined();
		revision++;
		return true;
	}

	/**
	 * WHAT: Adds one method's item lines onto another's.
	 * FUNCTION: A new item is copied in; one already there gets the quantity added and keeps the newer prices.
	 * WHY: Combining keeps every item each method made or used.
	 * PRE: Called with this object's lock held.
	 * POST: into holds both.
	 * RETURN: Nothing.
	 * THROWS: Nothing.
	 */
	private static void addLines(Map<Integer, Line> from, Map<Integer, Line> into)
	{
		for (Line line : from.values())
		{
			add(into, line.itemId, line.name, line.quantity, line.unitPrice, line.haPrice, line.reward);
		}
	}

	/**
	 * WHAT: Adds one log onto another and keeps only the newest.
	 * FUNCTION: It adds everything, sorts newest first with newestFirst, and trims to max.
	 * WHY: The trip and session logs keep 10 each, so a combined card shows the latest 10 of both.
	 * PRE: Called with this object's lock held.
	 * POST: into is newest first and no longer than max.
	 * RETURN: Nothing.
	 * THROWS: Nothing.
	 */
	private static <T> void addNewest(List<T> from, List<T> into, java.util.Comparator<T> newestFirst, int max)
	{
		into.addAll(from);
		into.sort(newestFirst);
		while (into.size() > max)
		{
			into.remove(into.size() - 1);
		}
	}

	synchronized boolean isEmpty()
	{
		return entries.isEmpty();
	}

	synchronized int getRevision()
	{
		return revision;
	}

	void setClock(LongSupplier clock)
	{
		this.clock = clock;
	}

	synchronized List<Saved> exportState()
	{
		List<Saved> out = new ArrayList<>(entries.size());
		for (Entry e : entries.values())
		{
			Saved s = new Saved();
			s.name = e.name;
			s.skill = e.skill;
			s.area = e.area;
			s.xp = new LinkedHashMap<>(e.xp);
			s.made = save(e.made);
			s.used = save(e.used);
			s.dropped = new HashMap<>(e.dropped);
			s.actions = e.actions;
			s.activeMillis = e.activity.getActiveMillis();
			s.lastMillis = e.activity.getLastMillis();
			s.tripMillis = e.trip.getTripMillis(0, false);
			s.fightMillis = e.trip.getFightMillis();
			s.games = e.games;
			s.bestXpPerHour = e.bestXpPerHour;
			s.trips = new ArrayList<>(e.trips);
			s.sessions = new ArrayList<>(e.sessions);
			s.includes = e.includes.isEmpty() ? null : new ArrayList<>(e.includes);
			out.add(s);
		}
		return out;
	}

	private static List<SavedLine> save(Map<Integer, Line> lines)
	{
		List<SavedLine> out = new ArrayList<>();
		for (Line line : lines.values())
		{
			SavedLine l = new SavedLine();
			l.id = line.itemId;
			l.name = line.name;
			l.quantity = line.quantity;
			l.unitPrice = line.unitPrice;
			l.haPrice = line.haPrice;
			l.reward = line.reward;
			out.add(l);
		}
		return out;
	}

	/**
	 * Replaces everything with saved data. Bad entries are skipped rather than failing the load.
	 */
	synchronized void importState(Collection<Saved> saved)
	{
		entries.clear();
		current = null;
		for (Saved s : saved == null ? Collections.<Saved>emptyList() : saved)
		{
			if (s == null || s.name == null || s.name.trim().isEmpty() || s.skill == null)
			{
				continue;
			}
			Entry e = new Entry(s.name, s.skill);
			e.area = s.area;
			if (s.xp != null)
			{
				s.xp.forEach((skill, n) ->
				{
					if (skill != null && n != null && n > 0)
					{
						e.xp.put(skill, n);
					}
				});
			}
			load(s.made, e.made);
			load(s.used, e.used);
			if (s.dropped != null)
			{
				s.dropped.forEach((id, n) ->
				{
					if (id != null && n != null && n > 0)
					{
						e.dropped.put(id, n);
					}
				});
			}
			e.actions = Math.max(0, s.actions);
			e.activity.restore(s.activeMillis, s.lastMillis);
			e.trip.restore(s.tripMillis, s.fightMillis);
			e.games = Math.max(0, s.games);
			e.bestXpPerHour = Math.max(0, s.bestXpPerHour);
			for (Trip t : s.trips == null ? Collections.<Trip>emptyList() : s.trips)
			{
				if (t != null && t.millis > 0 && e.trips.size() < TRIPS_KEPT)
				{
					e.trips.add(t);
				}
			}
			for (Session x : s.sessions == null ? Collections.<Session>emptyList() : s.sessions)
			{
				if (x != null && x.activeMillis > 0 && e.sessions.size() < SESSIONS_KEPT)
				{
					e.sessions.add(x);
				}
			}
			for (String n : s.includes == null ? Collections.<String>emptyList() : s.includes)
			{
				if (n != null && !n.trim().isEmpty() && !n.equals(e.name))
				{
					e.includes.add(n);
				}
			}
			entries.put(e.name, e);
		}
		rebuildCombined();
		revision++;
	}

	private static void load(List<SavedLine> saved, Map<Integer, Line> into)
	{
		if (saved == null)
		{
			return;
		}
		for (SavedLine l : saved)
		{
			if (l != null && l.quantity > 0)
			{
				into.put(l.id, new Line(l.id, l.name == null ? "Unknown" : l.name, l.quantity, l.unitPrice, l.haPrice, l.reward));
			}
		}
	}
}
