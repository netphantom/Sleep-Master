"""Small GRU sequence model: input is a sequence of per-30s-epoch
feature vectors (one subject-night), output is a per-epoch 4-class
softmax (many-to-many). Masking (via Keras' Masking layer, matched to
build_sequences()' zero-padding) so padded epochs don't affect the
loss/gradient."""

import tensorflow as tf


def build_model(n_features: int, n_classes: int = 4, hidden_units: int = 64) -> tf.keras.Model:
    inputs = tf.keras.Input(shape=(None, n_features))
    x = tf.keras.layers.Masking(mask_value=0.0)(inputs)
    x = tf.keras.layers.GRU(hidden_units, return_sequences=True)(x)
    x = tf.keras.layers.GRU(hidden_units // 2, return_sequences=True)(x)
    outputs = tf.keras.layers.Dense(n_classes, activation="softmax")(x)
    return tf.keras.Model(inputs=inputs, outputs=outputs, name="sleepstage_gru")


def build_step_model(n_features: int, n_classes: int = 4, hidden_units: int = 64) -> tf.keras.Model:
    """One epoch of build_model at a time, with the two GRU states as explicit
    inputs and outputs: (x, h1, h2) -> (p, h1_next, h2_next). Carrying the
    state forward by hand is exactly what the training model does over a
    whole night, which a fixed window with a reset state is not. Same weighted
    layers in the same order (Masking has none), so the trained weights
    transfer with set_weights. No Masking here: a real normalized epoch is
    never the all-zero padding vector."""
    x_in = tf.keras.Input(shape=(n_features,), batch_size=1, name="x")
    h1_in = tf.keras.Input(shape=(hidden_units,), batch_size=1, name="h1")
    h2_in = tf.keras.Input(shape=(hidden_units // 2,), batch_size=1, name="h2")
    x = tf.keras.layers.Reshape((1, n_features))(x_in)
    x, h1_next = tf.keras.layers.GRU(hidden_units, return_sequences=True, return_state=True, unroll=True)(
        x, initial_state=h1_in
    )
    x, h2_next = tf.keras.layers.GRU(hidden_units // 2, return_sequences=True, return_state=True, unroll=True)(
        x, initial_state=h2_in
    )
    p = tf.keras.layers.Dense(n_classes, activation="softmax")(tf.keras.layers.Reshape((hidden_units // 2,))(x))
    return tf.keras.Model(inputs=[x_in, h1_in, h2_in], outputs=[p, h1_next, h2_next], name="sleepstage_gru_step")
