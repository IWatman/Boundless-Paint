// SPDX-License-Identifier: GPL-2.0-or-later
#pragma once
#include <QGridLayout>
#include <QLineEdit>
#include <QTouchEvent>
#include <QMimeData>
#include <QScrollBar>
#include <QTimer>
#include <QDragEnterEvent>
#include <QContextMenuEvent>
#include <QPushButton>
#include <KoCompositeOpRegistry.h>
#include <KoCompositeOp.h>
#include <KoColorSpace.h>
#include "kis_node_filter_proxy_model.h"
#include "kis_layer_properties_icons.h"
#include "kis_node_manager.h"
#include "widgets/kis_cmb_composite.h"

inline void positionLayerPanel(QWidget *panel, const QSize &window, int menuHeight)
{
    panel->setGeometry(qMax(0, window.width() - 116), menuHeight + 56, 108,
                       qBound(100, window.height() - menuHeight - 112, 520));
}

// Render Krita's live node model as touch-sized layer thumbnails.
class BoundlessLayerDelegate : public QStyledItemDelegate
{
public:
    using QStyledItemDelegate::QStyledItemDelegate;
    static constexpr int thumbnailSize = 80;

    QSize sizeHint(const QStyleOptionViewItem &, const QModelIndex &) const override
    {
        return QSize(82, 82);
    }

    void paint(QPainter *painter, const QStyleOptionViewItem &option,
               const QModelIndex &index) const override
    {
        painter->save();
        painter->setRenderHint(QPainter::Antialiasing);
        QRect tile = option.rect.adjusted(4, 4, -4, -4);
        const bool active = index.data(KisNodeModel::ActiveRole).toBool();
        const auto properties = index.data(KisNodeModel::PropertiesRole).value<KisBaseNode::PropertyList>();
        bool hidden = false;
        bool locked = false;
        for (const auto &property : properties) {
            if (property.id == KisLayerPropertiesIcons::visible.id()) hidden = !property.state.toBool();
            if (property.id == KisLayerPropertiesIcons::locked.id()) locked = property.state.toBool();
        }
        painter->fillRect(tile, QColor(225, 225, 225));
        const int checkSize = 9;
        painter->save();
        painter->setClipRect(tile);
        for (int y = tile.top(); y <= tile.bottom(); y += checkSize) {
            for (int x = tile.left(); x <= tile.right(); x += checkSize) {
                if (((x - tile.left()) / checkSize + (y - tile.top()) / checkSize) % 2) {
                    painter->fillRect(QRect(x, y, checkSize, checkSize), QColor(192, 192, 192));
                }
            }
        }
        const QImage thumbnail = index.data(int(KisNodeModel::BeginThumbnailRole) + thumbnailSize).value<QImage>();
        if (!thumbnail.isNull()) {
            const QSize fitted = thumbnail.size().scaled(tile.size(), Qt::KeepAspectRatio);
            const QRect target(QPoint(tile.center().x() - fitted.width() / 2,
                                      tile.center().y() - fitted.height() / 2), fitted);
            painter->setOpacity(hidden ? 0.4 : 1.0);
            painter->drawImage(target, thumbnail);
            painter->setOpacity(1.0);
        }
        painter->restore();
        painter->setPen(QPen(active ? QColor(239, 64, 87) : QColor(115, 115, 115), active ? 3 : 1));
        painter->setBrush(Qt::NoBrush);
        painter->drawRoundedRect(tile.adjusted(1, 1, -1, -1), 2, 2);
        const QRect eye(tile.right() - 23, tile.top() + 3, 20, 15);
        painter->setPen(QPen(hidden ? QColor(150, 150, 150) : QColor(80, 80, 80), 2));
        painter->setBrush(QColor(245, 245, 245, 220));
        painter->drawEllipse(eye);
        painter->setBrush(hidden ? QColor(150, 150, 150) : QColor(80, 80, 80));
        painter->drawEllipse(eye.center(), 3, 3);
        if (hidden) painter->drawLine(eye.bottomLeft(), eye.topRight());
        const auto *model = qobject_cast<const KisNodeFilterProxyModel *>(index.model());
        const KisNodeSP node = model ? model->nodeFromIndex(index) : KisNodeSP();
        if (node && (locked || node->inherits("KisGroupLayer") || node->inherits("KisMask"))) {
            const QRect label = tile.adjusted(3, tile.height() - 23, -3, -3);
            painter->fillRect(label, QColor(32, 33, 35, 205));
            painter->setPen(Qt::white);
            const QString type = node->inherits("KisGroupLayer") ? i18n("Group") :
                                 node->inherits("KisMask") ? i18n("Mask") : QString();
            painter->drawText(label, Qt::AlignCenter, locked ? type + QStringLiteral(" ▣") : type);
        }
        painter->restore();
    }

};

class BoundlessLayerTree : public QTreeView
{
public:
    explicit BoundlessLayerTree(QWidget *parent) : QTreeView(parent)
    {
        setDragDropMode(QAbstractItemView::DragDrop);
        setDefaultDropAction(Qt::MoveAction);
        setDropIndicatorShown(true);
        setAutoScroll(true);
        setEditTriggers(QAbstractItemView::NoEditTriggers);
        setAttribute(Qt::WA_InputMethodEnabled, false);
        viewport()->setAttribute(Qt::WA_InputMethodEnabled, false);
        viewport()->setAttribute(Qt::WA_AcceptTouchEvents);
        hold.setSingleShot(true);
        hold.setInterval(420);
        connect(&hold, &QTimer::timeout, this, [this] {
            if (pressedIndex.isValid() && !scrolling && !dragging && !eyePressed) openOptions(pressedIndex);
        });
    }

protected:
    void contextMenuEvent(QContextMenuEvent *event) override
    {
        const bool keyboard = event->reason() == QContextMenuEvent::Keyboard;
        const auto index = keyboard ? currentIndex() : indexAt(event->pos());
        if (keyboard && !optionsPending) optionsHandled = false;
        if (index.isValid() && !scrolling && !dragging && !eyePressed && !optionsHandled &&
            (keyboard || !eyeRect(index).contains(event->pos()))) {
            hold.stop();
            openOptions(index);
        }
        event->accept();
    }

    bool viewportEvent(QEvent *event) override
    {
        const auto type = event->type();
        if (type != QEvent::TouchBegin && type != QEvent::TouchUpdate &&
            type != QEvent::TouchEnd && type != QEvent::TouchCancel) {
            return QTreeView::viewportEvent(event);
        }
        event->accept();
        const auto points = static_cast<QTouchEvent *>(event)->touchPoints();
        if (type == QEvent::TouchCancel || points.size() != 1) {
            resetPress();
            touchActive = false;
            optionsHandled = true;
            return true;
        }
        const QPoint pos = points.first().pos().toPoint();
        const auto index = indexAt(pos);
        if (type == QEvent::TouchBegin) {
            resetPress();
            touchActive = true;
            optionsHandled = false;
            pressPosition = pos;
            pressedIndex = index;
            initialScroll = verticalScrollBar()->value();
            eyePressed = index.isValid() && eyeRect(index).contains(pos);
            if (index.isValid() && !eyePressed) {
                hold.start();
            }
        } else if (!touchActive) {
            return true;
        } else if (type == QEvent::TouchUpdate) {
            if ((pos - pressPosition).manhattanLength() > QApplication::startDragDistance()) {
                if (!dragging && !scrolling) {
                    dragging = hold.isActive() && hold.remainingTime() < 180;
                    scrolling = !dragging;
                    hold.stop();
                }
                if (scrolling) verticalScrollBar()->setValue(initialScroll + pressPosition.y() - pos.y());
                if (dragging && pos.y() < 24) verticalScrollBar()->setValue(verticalScrollBar()->value() - 12);
                if (dragging && pos.y() > viewport()->height() - 24) verticalScrollBar()->setValue(verticalScrollBar()->value() + 12);
            }
        } else {
            hold.stop();
            if (dragging && index.isValid() && pressedIndex.isValid() && index != pressedIndex) {
                std::unique_ptr<QMimeData> data(model()->mimeData({pressedIndex}));
                if (data) {
                    const QRect rect = visualRect(index);
                    const int row = index.row() + (pos.y() > rect.center().y() ? 1 : 0);
                    model()->dropMimeData(data.get(), Qt::MoveAction, row, 0, index.parent());
                }
            } else if (!scrolling && !dragging && !optionsHandled && index == pressedIndex && index.isValid()) {
                if (eyePressed) {
                    if (eyeRect(index).contains(pos)) toggleVisibility(index);
                } else {
                    setCurrentIndex(index);
                }
            }
            optionsHandled = optionsHandled || scrolling || dragging || eyePressed;
            resetPress();
            touchActive = false;
        }
        return true;
    }

    void dragEnterEvent(QDragEnterEvent *event) override
    {
        auto *data = const_cast<QMimeData *>(event->mimeData());
        model()->setData(QModelIndex(), QVariant::fromValue(static_cast<void *>(data)), KisNodeModel::DropEnabled);
        QTreeView::dragEnterEvent(event);
    }

    void mouseMoveEvent(QMouseEvent *event) override
    {
        if ((event->pos() - pressPosition).manhattanLength() > QApplication::startDragDistance()) {
            hold.stop();
            pendingVisibility = QPersistentModelIndex();
        }
        if (eyePressed || optionsHandled) {
            event->accept();
            return;
        }
        QTreeView::mouseMoveEvent(event);
    }

    void mousePressEvent(QMouseEvent *event) override
    {
        const QModelIndex index = indexAt(event->pos());
        // Qt Android can synthesize a right click in the middle of a touch hold.
        // Keep the touch gesture and never let the tree select a layer through its eye.
        const bool onEye = index.isValid() && eyeRect(index).contains(event->pos());
        if (event->button() != Qt::LeftButton && (eyePressed || onEye)) {
            event->accept();
            return;
        }
        resetPress();
        optionsHandled = false;
        pressPosition = event->pos();
        if (onEye) {
            eyePressed = true;
            pendingVisibility = index;
            event->accept();
            return;
        }
        QTreeView::mousePressEvent(event);
        if (index.isValid() && event->button() == Qt::LeftButton) {
            pressedIndex = index;
            hold.start();
        }
    }

    void mouseReleaseEvent(QMouseEvent *event) override
    {
        if (event->button() != Qt::LeftButton && eyePressed) {
            event->accept();
            return;
        }
        const QPersistentModelIndex visibility = pendingVisibility;
        const bool consumed = eyePressed;
        resetPress();
        if (consumed) {
            if (event->button() == Qt::LeftButton && visibility.isValid() &&
                indexAt(event->pos()) == visibility && eyeRect(visibility).contains(event->pos())) {
                toggleVisibility(visibility);
            }
            event->accept();
            return;
        }
        QTreeView::mouseReleaseEvent(event);
    }

private:
    QRect eyeRect(const QModelIndex &index) const
    {
        const QRect tile = visualRect(index).adjusted(4, 4, -4, -4);
        return QRect(tile.right() - 31, tile.top(), 32, 30);
    }

    void resetPress()
    {
        hold.stop();
        pressedIndex = QPersistentModelIndex();
        pendingVisibility = QPersistentModelIndex();
        eyePressed = false;
        dragging = false;
        scrolling = false;
    }

    void openOptions(const QModelIndex &index)
    {
        const QPersistentModelIndex target(index);
        if (optionsPending || optionsHandled) return;
        hold.stop();
        optionsHandled = true;
        optionsPending = true;
        QTimer::singleShot(0, this, [this, target] {
            if (target.isValid() && isVisible()) {
                setCurrentIndex(target);
                emit doubleClicked(target);
            }
            optionsPending = false;
        });
    }

    void toggleVisibility(const QModelIndex &index)
    {
        auto properties = index.data(KisNodeModel::PropertiesRole).value<KisBaseNode::PropertyList>();
        for (auto &property : properties) {
            if (property.id == KisLayerPropertiesIcons::visible.id() && property.isMutable) {
                property.state = !property.state.toBool();
                model()->setData(index, QVariant::fromValue(properties), KisNodeModel::PropertiesRole);
                break;
            }
        }
    }

    QTimer hold;
    bool optionsPending = false;
    bool optionsHandled = false;
    bool touchActive = false;
    bool eyePressed = false;
    bool dragging = false;
    int initialScroll = 0;
    bool scrolling = false;
    QPoint pressPosition;
    QPersistentModelIndex pressedIndex;
    QPersistentModelIndex pendingVisibility;
};

inline void showLayerOptions(QWidget *panel, KisViewManager *view)
{
    auto *manager = view->nodeManager();
    const KisNodeSP node = manager->activeNode();
    if (!node) return;

    QDialog dialog(panel, Qt::Dialog | Qt::FramelessWindowHint);
    auto *layout = new QVBoxLayout(&dialog);
    auto *name = new QLineEdit(node->name(), &dialog);
    name->setMinimumHeight(40);
    layout->addWidget(name);
    QObject::connect(name, &QLineEdit::editingFinished, &dialog, [manager, node, name] {
        const QString value = name->text().trimmed();
        if (!value.isEmpty() && manager->activeNode() == node) manager->setNodeName(node, value);
    });

    if (node->isEditable(false) && node->inherits("KisLayer")) {
        auto *opacity = new QSlider(Qt::Horizontal, &dialog);
        opacity->setRange(0, 100);
        opacity->setValue(qRound(node->opacity() * 100.0 / 255));
        auto *label = new QLabel(&dialog);
        auto updateLabel = [label](int value) { label->setText(i18n("Opacity: %1%", value)); };
        updateLabel(opacity->value());
        layout->addWidget(label);
        layout->addWidget(opacity);
        QObject::connect(opacity, &QSlider::valueChanged, &dialog, [=](int value) {
            updateLabel(value);
            if (manager->activeNode() == node) manager->setNodeOpacity(node, qRound(value * 255.0 / 100));
        });
        if (const auto *op = node->compositeOp()) {
            auto *blend = new KisCompositeOpComboBox(&dialog);
            blend->validate(op->colorSpace());
            blend->selectCompositeOp(KoCompositeOpRegistry::instance().getKoID(op->id()));
            layout->addWidget(blend);
            QObject::connect(blend, QOverload<int>::of(&QComboBox::activated), &dialog, [=](int) {
                if (manager->activeNode() != node) return;
                const auto *selected = op->colorSpace()->compositeOp(blend->selectedCompositeOp().id());
                if (selected) manager->setNodeCompositeOp(node, selected);
            });
        }
    }

    auto *grid = new QGridLayout();
    layout->addLayout(grid);
    int position = 0;
    auto addAction = [&](const char *id, const QString &label) {
        auto *action = view->actionManager()->actionByName(id);
        if (!action) return;
        auto *button = new QPushButton(label, &dialog);
        button->setMinimumHeight(44);
        button->setEnabled(action->isEnabled());
        grid->addWidget(button, position / 2, position % 2);
        ++position;
        QObject::connect(button, &QPushButton::clicked, &dialog, [&, action] {
            dialog.accept();
            if (manager->activeNode() == node) action->trigger();
        });
    };
    addAction("move_layer_up", i18n("Move up"));
    addAction("move_layer_down", i18n("Move down"));
    addAction("duplicatelayer", i18n("Duplicate"));
    addAction("toggle_layer_lock", node->userLocked() ? i18n("Unlock") : i18n("Lock"));
    addAction("create_quick_group", i18n("Group"));
    addAction("add_new_transparency_mask", i18n("Mask"));
    addAction("merge_layer", i18n("Merge down"));
    addAction("remove_layer", i18n("Delete"));
    auto *close = new QPushButton(i18n("Close"), &dialog);
    layout->addWidget(close);
    QObject::connect(close, &QPushButton::clicked, &dialog, &QDialog::accept);
    dialog.resize(310, dialog.sizeHint().height());
    dialog.move(panel->mapToGlobal(QPoint(-dialog.width() - 8, 0)));
    dialog.exec();
}
