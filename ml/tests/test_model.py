import numpy as np

from sleepstage.model import build_model, build_step_model


def test_build_model_forward_pass_output_shape():
    model = build_model(n_features=8, n_classes=4, hidden_units=16)

    batch, seq_len, n_features = 3, 10, 8
    dummy_input = np.random.default_rng(0).normal(size=(batch, seq_len, n_features)).astype(np.float32)

    output = model(dummy_input, training=False)

    assert output.shape == (batch, seq_len, 4)
    # softmax output: each epoch's 4-class distribution sums to ~1
    sums = np.asarray(output).sum(axis=-1)
    assert np.allclose(sums, 1.0, atol=1e-4)


def test_step_model_gets_the_training_model_weights():
    # The single-step model is the one that goes on the phone: it must be able
    # to take the trained weights as they are.
    trained = build_model(n_features=8, n_classes=4, hidden_units=16)
    step = build_step_model(n_features=8, n_classes=4, hidden_units=16)
    step.set_weights(trained.get_weights())

    p, h1, h2 = step([np.zeros((1, 8), np.float32), np.zeros((1, 16), np.float32), np.zeros((1, 8), np.float32)])

    assert p.shape == (1, 4) and h1.shape == (1, 16) and h2.shape == (1, 8)
