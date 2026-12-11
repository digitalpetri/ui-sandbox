package com.digitalpetri.swingagent.ui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

class BlocksTest {

  // A picture's bytes are held in blocks; pieces added across a block's edge must come back in
  // order.
  @Test
  void holdsWhatWasAddedInTheOrderItWasAdded() {
    byte[] all = new byte[300_000];

    new SplittableRandom(5).nextBytes(all);

    // Added in pieces of every size, across the edges of the blocks they are held in.
    Blocks blocks = new Blocks();

    for (int from = 0, piece = 1;
        from < all.length;
        from += piece, piece = piece * 3 % 70_001 + 1) {
      blocks.append(all, from, Math.min(piece, all.length - from));
    }

    assertEquals(all.length, blocks.length());
    assertArrayEquals(all, blocks.toByteArray());
    assertArrayEquals(all, Blocks.of(all).toByteArray());
  }

  // A part copied out may start and end anywhere, across the edges of blocks.
  @Test
  void copiesAnyPartOfItselfIntoAnArray() {
    byte[] all = new byte[200_000];

    new SplittableRandom(6).nextBytes(all);

    Blocks blocks = Blocks.of(all);

    for (int[] part :
        new int[][] {
          {0, 1}, {0, 6144}, {65_530, 12}, {65_536, 65_536}, {131_071, 2}, {199_999, 1}
        }) {
      byte[] into = new byte[part[1] + 3];

      blocks.copy(part[0], into, part[1]);

      assertArrayEquals(
          Arrays.copyOfRange(all, part[0], part[0] + part[1]),
          Arrays.copyOf(into, part[1]),
          part[1] + " bytes from " + part[0]);
    }

    blocks.copy(200_000, new byte[0], 0);
  }
}
