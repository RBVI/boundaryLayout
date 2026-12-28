package edu.ucsf.rbvi.boundaryLayout.internal.layouts;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import prefuse.util.force.ForceItem;

/**
 * Moves overlapping nodes apart once the force simulation is done. Each pass pushes every pair of
 * overlapping nodes away from each other along the axis which needs the smallest move. Nodes which are 
 * still stuck afterwards, usually at a wall, are moved to the closest free location. A node is only moved to locations which its constraint accepts, so nodes never leave their boundaries.
 */
class OverlapRemover {
	private static final int MAX_PASSES = 100;
	/** How far to look for a free location, in steps of half the size of the node */
	private static final int MAX_RINGS = 100;
	/** Give up on a boundary after this many of its nodes could not be placed, since it is full */
	private static final int MAX_FAILURES = 10;
	/** Space left between two nodes which have been pushed apart */
	private static final double GAP = 2.;
	/** Overlaps smaller than this are ignored */
	private static final double TOLERANCE = 0.1;

	/**
	 * Restricts where a node can be placed
	 */
	interface Constraint {
		/**
		 * Adjust the center location @param loc of the node @param item to the closest accepted location
		 * @return false if no accepted location was found, in which case the node should not be moved
		 */
		boolean constrain(ForceItem item, double[] loc);
	}

	private final List<ForceItem> items;
	private final Constraint constraint;
	private double cellWidth = 1.;
	private double cellHeight = 1.;
	private Map<Long, List<Integer>> grid;

	OverlapRemover(List<ForceItem> items, Constraint constraint) {
		this.items = items;
		this.constraint = constraint;
	}

	/**
	 * Remove as many overlaps as possible. Overlaps remain
	 * if a boundary is too small for its nodes.
	 */
	void run() {
		for(ForceItem item : items) {
			cellWidth = Math.max(cellWidth, item.dimensions[0] + GAP);
			cellHeight = Math.max(cellHeight, item.dimensions[1] + GAP);
		}

		for(int pass = 0; pass < MAX_PASSES; pass++)
			if(!runPass())
				return;
		relocateStuckNodes();
	}

	private void buildGrid() {
		grid = new HashMap<>();
		for(int i = 0; i < items.size(); i++)
			addToGrid(i);
	}

	private void addToGrid(int index) {
		long key = key(items.get(index));
		List<Integer> cell = grid.get(key);
		if(cell == null) {
			cell = new ArrayList<>();
			grid.put(key, cell);
		}
		cell.add(index);
	}

	/** Private method
	 * Move every node which still overlaps another one to the closest free location
	 */
	private void relocateStuckNodes() {
		buildGrid();
		Map<Object, Integer> failures = new HashMap<>();
		for(int i = 0; i < items.size(); i++) {
			ForceItem item = items.get(i);
			if(isFree(i, item.location[0], item.location[1]) || failures.getOrDefault(item.category, 0) >= MAX_FAILURES)
				continue;
			double[] loc = findFreeLocation(i);
			if(loc == null) {
				failures.put(item.category, failures.getOrDefault(item.category, 0) + 1);
				continue;
			}
			grid.get(key(item)).remove(Integer.valueOf(i));
			item.location[0] = (float) loc[0];
			item.location[1] = (float) loc[1];
			addToGrid(i);
		}
	}

	/** Private method
	 * Search in square rings of increasing size around the node
	 * @return the closest location found in the first ring having one, or null if there is none
	 */
	private double[] findFreeLocation(int index) {
		ForceItem item = items.get(index);
		double stepX = Math.max(1., item.dimensions[0] / 2.);
		double stepY = Math.max(1., item.dimensions[1] / 2.);
		for(int ring = 1; ring <= MAX_RINGS; ring++) {
			double[] best = null;
			double bestDistance = Double.MAX_VALUE;
			for(int x = -ring; x <= ring; x++) {
				int stepInRing = Math.abs(x) == ring ? 1 : 2 * ring;
				for(int y = -ring; y <= ring; y += stepInRing) {
					double[] loc = { item.location[0] + x * stepX, item.location[1] + y * stepY };
					if(!constraint.constrain(item, loc) || !isFree(index, loc[0], loc[1]))
						continue;
					double distance = Math.hypot(loc[0] - item.location[0], loc[1] - item.location[1]);
					if(distance < bestDistance) {
						best = loc;
						bestDistance = distance;
					}
				}
			}
			if(best != null)
				return best;
		}
		return null;
	}

	/** Private method
	 * @return true if the node would not overlap any other node at the given location
	 */
	private boolean isFree(int index, double locX, double locY) {
		ForceItem item = items.get(index);
		int cellX = cell(locX, cellWidth);
		int cellY = cell(locY, cellHeight);
		for(int x = cellX - 1; x <= cellX + 1; x++) {
			for(int y = cellY - 1; y <= cellY + 1; y++) {
				List<Integer> others = grid.get(key(x, y));
				if(others == null)
					continue;
				for(int i : others) {
					ForceItem other = items.get(i);
					if(i != index 
							&& (item.dimensions[0] + other.dimensions[0]) / 2. - Math.abs(other.location[0] - locX) > TOLERANCE
							&& (item.dimensions[1] + other.dimensions[1]) / 2. - Math.abs(other.location[1] - locY) > TOLERANCE)
						return false;
				}
			}
		}
		return true;
	}

	/** Private method
	 * Cells are at least as large as the largest node, so overlapping nodes are always in adjacent cells
	 * @return true if any overlapping nodes were found
	 */
	private boolean runPass() {
		buildGrid();
		boolean found = false;
		for(int i = 0; i < items.size(); i++) {
			ForceItem item = items.get(i);
			int cellX = cell(item.location[0], cellWidth);
			int cellY = cell(item.location[1], cellHeight);
			for(int x = cellX - 1; x <= cellX + 1; x++) {
				for(int y = cellY - 1; y <= cellY + 1; y++) {
					List<Integer> others = grid.get(key(x, y));
					if(others == null)
						continue;
					for(int other : others)
						if(other > i && separate(item, items.get(other), i + other))
							found = true;
				}
			}
		}
		return found;
	}

	private static int cell(double location, double size) {
		return (int) Math.floor(location / size);
	}

	private long key(ForceItem item) {
		return key(cell(item.location[0], cellWidth), cell(item.location[1], cellHeight));
	}

	private static long key(int x, int y) {
		return ((long) x << 32) ^ (y & 0xffffffffL);
	}

	/** Private method
	 * Push two nodes apart if they overlap. If one of them is blocked, then the other makes up for it.
	 * @param tieBreak chooses the direction for nodes at the same location
	 * @return true if the nodes were overlapping
	 */
	private boolean separate(ForceItem a, ForceItem b, int tieBreak) {
		double dx = b.location[0] - a.location[0];
		double dy = b.location[1] - a.location[1];
		double overlapX = (a.dimensions[0] + b.dimensions[0]) / 2. - Math.abs(dx);
		double overlapY = (a.dimensions[1] + b.dimensions[1]) / 2. - Math.abs(dy);
		if(overlapX <= TOLERANCE || overlapY <= TOLERANCE)
			return false;

		int axis = overlapX < overlapY ? 0 : 1;
		if(!push(a, b, axis, axis == 0 ? dx : dy, axis == 0 ? overlapX : overlapY, tieBreak))
			push(a, b, 1 - axis, axis == 0 ? dy : dx, axis == 0 ? overlapY : overlapX, tieBreak);
		return true;
	}

	/** Private method
	 * @return true if at least one of the nodes was moved
	 */
	private boolean push(ForceItem a, ForceItem b, int axis, double diff, double overlap, int tieBreak) {
		double direction = diff != 0. ? Math.signum(diff) : (tieBreak % 2 == 0 ? 1. : -1.);
		double distance = overlap + GAP;
		double movedA = move(a, axis, -direction * distance / 2.);
		double movedB = move(b, axis, direction * (distance - movedA));
		if(movedA + movedB < distance - TOLERANCE)
			movedA += move(a, axis, -direction * (distance - movedA - movedB));
		return movedA + movedB > TOLERANCE;
	}

	/** Private method
	 * @return how far the node was moved in the requested direction
	 */
	private double move(ForceItem item, int axis, double distance) {
		double[] loc = { item.location[0], item.location[1] };
		double before = loc[axis];
		loc[axis] += distance;
		if(!constraint.constrain(item, loc))
			return 0.;
		double moved = (loc[axis] - before) * Math.signum(distance);
		if(moved <= 0.)
			return 0.;
		item.location[0] = (float) loc[0];
		item.location[1] = (float) loc[1];
		return moved;
	}
}
