// SPDX-License-Identifier: BSD-3-Clause
//go:build !windows || !amd64

package pinprovider

import "meshshine.local/windows-session/pinplan"

func NewOfficial() (*Provider, error) { return nil, pinplan.ErrDenied }

func NewStandalone() (*Provider, error) { return nil, pinplan.ErrDenied }
func NewInstalled() (*Provider, error)  { return nil, pinplan.ErrDenied }
