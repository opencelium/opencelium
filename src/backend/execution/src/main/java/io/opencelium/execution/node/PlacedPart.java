package io.opencelium.execution.node;

/** A part of a node that the engine reads before a run. {@link PlacedText#allIn} finds the parts of a node. */
public sealed interface PlacedPart permits PlacedText, PlacedNumber, PlacedScript {

}
