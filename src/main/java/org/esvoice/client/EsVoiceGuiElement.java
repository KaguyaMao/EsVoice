package org.esvoice.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 零外部依赖的轻量 UI 节点基类，用于在 EsVoice 内无痛替换 MUtil {@code GuiElement}。
 */
class EsVoiceGuiElement {
    private int x;
    private int y;
    private int width;
    private int height;
    private boolean visible = true;
    private boolean focused;
    private final List<EsVoiceGuiElement> children = new ArrayList<>();

    EsVoiceGuiElement(int x, int y, int width, int height) {
        this.x = x;
        this.y = y;
        this.width = Math.max(0, width);
        this.height = Math.max(0, height);
    }

    public int getX() { return x; }
    public int getY() { return y; }
    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public void setX(int x) { this.x = x; }
    public void setY(int y) { this.y = y; }
    public void setWidth(int width) { this.width = Math.max(0, width); }
    public void setHeight(int height) { this.height = Math.max(0, height); }
    public boolean isVisible() { return visible; }
    public void setVisible(boolean visible) { this.visible = visible; }
    public boolean hasFocus() { return focused; }
    protected void setFocused(boolean focused) { this.focused = focused; }

    public void addChild(EsVoiceGuiElement child) {
        if (child != null) {
            children.add(child);
        }
    }

    public List<EsVoiceGuiElement> getChildren() {
        return children;
    }

    public void updateFocusState(int refX, int refY, int mouseX, int mouseY) {
        if (!visible) {
            focused = false;
            return;
        }
        int absX = refX + x;
        int absY = refY + y;
        focused = mouseX >= absX && mouseX < absX + width && mouseY >= absY && mouseY < absY + height;
        for (EsVoiceGuiElement child : children) {
            child.updateFocusState(absX, absY, mouseX, mouseY);
        }
    }

    public void draw(GuiGraphics graphics, int refX, int refY, int screenWidth, int screenHeight,
                     int mouseX, int mouseY, float partialTick) {
        if (!visible) {
            return;
        }
        drawChildren(graphics, refX + x, refY + y, screenWidth, screenHeight, mouseX, mouseY, partialTick);
    }

    protected void drawChildren(GuiGraphics graphics, int refX, int refY, int screenWidth, int screenHeight,
                                int mouseX, int mouseY, float partialTick) {
        for (EsVoiceGuiElement child : children) {
            if (child.isVisible()) {
                child.draw(graphics, refX, refY, screenWidth, screenHeight, mouseX, mouseY, partialTick);
            }
        }
    }

    public boolean onMouseClick(int mouseX, int mouseY, int button) {
        if (!visible) {
            return false;
        }
        for (int i = children.size() - 1; i >= 0; i--) {
            if (children.get(i).onMouseClick(mouseX, mouseY, button)) {
                return true;
            }
        }
        return false;
    }

    public void onMouseRelease(int mouseX, int mouseY, int button) {
        for (int i = children.size() - 1; i >= 0; i--) {
            children.get(i).onMouseRelease(mouseX, mouseY, button);
        }
    }

    public boolean onMouseScroll(double mouseX, double mouseY, double delta) {
        if (!visible) {
            return false;
        }
        for (int i = children.size() - 1; i >= 0; i--) {
            if (children.get(i).onMouseScroll(mouseX, mouseY, delta)) {
                return true;
            }
        }
        return false;
    }

    public boolean onKeyPress(int keyCode, int scanCode, int modifiers) {
        if (!visible) {
            return false;
        }
        for (int i = children.size() - 1; i >= 0; i--) {
            if (children.get(i).onKeyPress(keyCode, scanCode, modifiers)) {
                return true;
            }
        }
        return false;
    }

    public boolean onKeyRelease(int keyCode, int scanCode, int modifiers) {
        if (!visible) {
            return false;
        }
        for (int i = children.size() - 1; i >= 0; i--) {
            if (children.get(i).onKeyRelease(keyCode, scanCode, modifiers)) {
                return true;
            }
        }
        return false;
    }

    public boolean onCharType(char codePoint, int modifiers) {
        if (!visible) {
            return false;
        }
        for (int i = children.size() - 1; i >= 0; i--) {
            if (children.get(i).onCharType(codePoint, modifiers)) {
                return true;
            }
        }
        return false;
    }

    public List<Component> getTooltipLines() {
        if (!visible) {
            return null;
        }
        for (int i = children.size() - 1; i >= 0; i--) {
            List<Component> lines = children.get(i).getTooltipLines();
            if (lines != null && !lines.isEmpty()) {
                return lines;
            }
        }
        return null;
    }
}
