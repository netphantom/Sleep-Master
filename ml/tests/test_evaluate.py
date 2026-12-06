import numpy as np

from sleepstage.evaluate import evaluate


def test_evaluate_perfect_predictions_gives_kappa_one():
    y_true = np.array([0, 1, 2, 3, 0, 1, 2, 3])
    y_pred = y_true.copy()

    report = evaluate(y_true, y_pred, n_classes=4)

    assert report.accuracy == 1.0
    assert abs(report.cohens_kappa - 1.0) < 1e-9
    assert report.confusion_matrix.shape == (4, 4)
    assert report.confusion_matrix.trace() == 8  # everything on the diagonal


def test_evaluate_random_predictions_gives_low_kappa():
    rng = np.random.default_rng(0)
    y_true = rng.integers(0, 4, size=1000)
    y_pred = rng.integers(0, 4, size=1000)

    report = evaluate(y_true, y_pred, n_classes=4)

    assert report.cohens_kappa < 0.15  # near-zero for independent random labels


def test_balanced_accuracy_exposes_a_never_predicted_minority_class():
    # Plain accuracy hides the failure that matters most: the pilot run
    # scored 0.735 while never predicting REM once. Balanced accuracy is the
    # mean per-class recall, so a never-predicted class drags it down.
    y_true = np.array([0] * 90 + [3] * 10)
    y_pred = np.zeros(100, dtype=np.int64)

    report = evaluate(y_true, y_pred, n_classes=4)

    assert report.accuracy == 0.9
    assert report.balanced_accuracy == 0.5  # recall 1.0 on Wake, 0.0 on REM, classes absent from y_true ignored
