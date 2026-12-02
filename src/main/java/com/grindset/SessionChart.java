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

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.swing.JPanel;

/**
 * WHAT: A small bar chart of a method's XP/hr in your latest sessions, oldest on the left.
 * WHY: You can see at a glance whether you're getting faster; the best session is green and
 * the latest is brighter.
 * PRE: Built on the Swing thread from a snapshot's sessions (newest first).
 * POST: Not applicable.
 * RETURN: Not applicable.
 * THROWS: Nothing.
 */
final class SessionChart extends JPanel
{
	private static final int HEIGHT = 38;
	private static final Color BAR = new Color(120, 120, 120);
	private static final Color LATEST = new Color(200, 200, 200);
	private static final Color BEST = new Color(90, 200, 110);

	private final double[] rates;

	/**
	 * WHAT: Makes the chart.
	 * WHY: One per open card with at least two sessions.
	 * PRE: sessions is newest first.
	 * POST: The chart holds the rates oldest first; its name carries them, so the panel only
	 * redraws it when they change.
	 * RETURN: Not applicable.
	 * THROWS: Nothing.
	 */
	SessionChart(List<MethodStats.Session> sessions)
	{
		List<Double> list = new ArrayList<>();
		for (int i = sessions.size() - 1; i >= 0; i--)
		{
			list.add(sessions.get(i).xpPerHour());
		}
		rates = new double[list.size()];
		StringBuilder name = new StringBuilder("chart");
		for (int i = 0; i < rates.length; i++)
		{
			rates[i] = list.get(i);
			name.append(':').append(Math.round(rates[i]));
		}
		setName(name.toString());
		setOpaque(false);
		setToolTipText(String.format(Locale.US, "XP/hr in your last %d sessions, oldest on the left. Green is your best.",
			rates.length));
		setPreferredSize(new Dimension(10, HEIGHT));
	}

	/**
	 * WHAT: The height of each bar, as a fraction of the tallest.
	 * WHY: Kept apart so it can be tested.
	 * PRE: rates may be empty.
	 * POST: Nothing changes.
	 * RETURN: fractions from 0 to 1, in the same order
	 * THROWS: Nothing.
	 */
	static double[] heights(double[] rates)
	{
		double max = 0;
		for (double r : rates)
		{
			max = Math.max(max, r);
		}
		double[] out = new double[rates.length];
		for (int i = 0; i < rates.length; i++)
		{
			out[i] = max <= 0 ? 0 : Math.max(0, rates[i]) / max;
		}
		return out;
	}

	@Override
	protected void paintComponent(Graphics g)
	{
		super.paintComponent(g);
		Graphics2D g2 = (Graphics2D) g.create();
		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		double[] h = heights(rates);
		int best = 0;
		for (int i = 1; i < rates.length; i++)
		{
			if (rates[i] > rates[best])
			{
				best = i;
			}
		}
		int left = 8;
		int width = Math.max(1, getWidth() - left * 2);
		int gap = 3;
		int bar = Math.max(2, (width - gap * (rates.length - 1)) / Math.max(1, rates.length));
		int bottom = getHeight() - 3;
		for (int i = 0; i < rates.length; i++)
		{
			int height = (int) Math.round(h[i] * (HEIGHT - 8));
			g2.setColor(i == best ? BEST : i == rates.length - 1 ? LATEST : BAR);
			g2.fillRoundRect(left + i * (bar + gap), bottom - Math.max(2, height), bar, Math.max(2, height), 3, 3);
		}
		g2.dispose();
	}
}
