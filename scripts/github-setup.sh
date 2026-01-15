#!/bin/bash
#
# GitHub Repository Setup Script
# 
# This script initializes the git repository and prepares it for pushing to GitHub.
#
# Usage:
#   ./scripts/github-setup.sh <github-username> <repo-name>
#
# Example:
#   ./scripts/github-setup.sh myusername cache-benchmark-dicer
#

set -e

# Colors
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m'

log_info() { echo -e "${GREEN}[INFO]${NC} $1"; }
log_step() { echo -e "${BLUE}[STEP]${NC} $1"; }
log_warn() { echo -e "${YELLOW}[WARN]${NC} $1"; }

GITHUB_USER="${1:-YOUR_USERNAME}"
REPO_NAME="${2:-cache-benchmark-dicer}"

echo ""
echo "╔═══════════════════════════════════════════════════════════════════╗"
echo "║           GitHub Repository Setup                                  ║"
echo "╚═══════════════════════════════════════════════════════════════════╝"
echo ""

# Check if git is installed
if ! command -v git &> /dev/null; then
    log_warn "Git is not installed. Please install git first."
    exit 1
fi

# Initialize git repository if not already initialized
if [ ! -d ".git" ]; then
    log_step "Initializing git repository..."
    git init
    log_info "Git repository initialized"
else
    log_info "Git repository already initialized"
fi

# Configure git (if not configured)
if [ -z "$(git config user.email)" ]; then
    log_warn "Git user.email not configured. Please run:"
    echo "  git config user.email 'your-email@example.com'"
    echo "  git config user.name 'Your Name'"
fi

# Add all files
log_step "Adding files to git..."
git add -A

# Show status
log_info "Files staged for commit:"
git status --short

echo ""
echo "═══════════════════════════════════════════════════════════════════"
echo ""
echo "Next steps to push to GitHub:"
echo ""
echo "1. Create a new repository on GitHub:"
echo "   - Go to: https://github.com/new"
echo "   - Repository name: ${REPO_NAME}"
echo "   - Description: Cache benchmark comparing strategies (Dicer evaluation)"
echo "   - Make it Public or Private"
echo "   - Do NOT initialize with README, .gitignore, or license"
echo "   - Click 'Create repository'"
echo ""
echo "2. Commit and push (run these commands):"
echo ""
echo "   ${GREEN}# Commit all files${NC}"
echo "   git commit -m 'Initial commit: Cache benchmark for Dicer evaluation'"
echo ""
echo "   ${GREEN}# Set main branch${NC}"
echo "   git branch -M main"
echo ""
echo "   ${GREEN}# Add GitHub remote${NC}"
echo "   git remote add origin https://github.com/${GITHUB_USER}/${REPO_NAME}.git"
echo ""
echo "   ${GREEN}# Push to GitHub${NC}"
echo "   git push -u origin main"
echo ""
echo "═══════════════════════════════════════════════════════════════════"
echo ""
echo "After pushing, your repository will be available at:"
echo "  https://github.com/${GITHUB_USER}/${REPO_NAME}"
echo ""
