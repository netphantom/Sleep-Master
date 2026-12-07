"""Reports accuracy, Cohen's kappa, and a confusion matrix -- the same
metrics the sleep-staging literature uses, so our result is directly
comparable to the published kappa~0.4-0.6 benchmarks."""

from dataclasses import dataclass

import numpy as np


@dataclass(frozen=True)
class EvaluationReport:
    accuracy: float
    balanced_accuracy: float
    cohens_kappa: float
    confusion_matrix: np.ndarray
    per_class_f1: dict[int, float]


def _cohens_kappa(confusion: np.ndarray) -> float:
    n = confusion.sum()
    if n == 0:
        return 0.0
    observed_agreement = np.trace(confusion) / n
    row_marginals = confusion.sum(axis=1) / n
    col_marginals = confusion.sum(axis=0) / n
    expected_agreement = float(np.dot(row_marginals, col_marginals))
    if expected_agreement >= 1.0:
        return 1.0
    return (observed_agreement - expected_agreement) / (1.0 - expected_agreement)


def evaluate(y_true: np.ndarray, y_pred: np.ndarray, n_classes: int = 4) -> EvaluationReport:
    y_true = np.asarray(y_true)
    y_pred = np.asarray(y_pred)
    if y_true.shape != y_pred.shape:
        raise ValueError(f"y_true has shape {y_true.shape}, y_pred {y_pred.shape}")
    for name, labels in (("y_true", y_true), ("y_pred", y_pred)):
        if labels.size and not np.issubdtype(labels.dtype, np.integer):
            raise ValueError(f"{name} must hold integer class labels, not {labels.dtype}")
        if labels.size and (labels.min() < 0 or labels.max() >= n_classes):
            raise ValueError(f"{name} has labels outside 0..{n_classes - 1}")
    confusion = np.zeros((n_classes, n_classes), dtype=np.int64)
    for t, p in zip(y_true, y_pred):
        confusion[t, p] += 1

    accuracy = float(np.trace(confusion) / confusion.sum())
    kappa = _cohens_kappa(confusion)
    # Mean per-class recall over the classes actually present in y_true: the
    # metric to watch, because plain accuracy on a Wake-heavy
    # night hides a class the model never predicts at all.
    present = confusion.sum(axis=1) > 0
    recalls = np.diag(confusion)[present] / confusion.sum(axis=1)[present]
    balanced_accuracy = float(np.mean(recalls)) if present.any() else 0.0

    per_class_f1: dict[int, float] = {}
    for c in range(n_classes):
        tp = confusion[c, c]
        fp = confusion[:, c].sum() - tp
        fn = confusion[c, :].sum() - tp
        precision = tp / (tp + fp) if (tp + fp) > 0 else 0.0
        recall = tp / (tp + fn) if (tp + fn) > 0 else 0.0
        per_class_f1[c] = 2 * precision * recall / (precision + recall) if (precision + recall) > 0 else 0.0

    return EvaluationReport(accuracy=accuracy, balanced_accuracy=balanced_accuracy, cohens_kappa=kappa, confusion_matrix=confusion, per_class_f1=per_class_f1)
